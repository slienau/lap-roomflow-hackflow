package it.lap.roomflow.simulator.reading;

import it.lap.roomflow.simulator.SimulatorApplication;
import it.lap.roomflow.simulator.TestcontainersConfiguration;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** The simulator against a real broker, with a 1-second tick. */
@Testcontainers
class ReadingPublisherTests {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Container
    static final KafkaContainer kafka = new KafkaContainer(TestcontainersConfiguration.KAFKA_IMAGE);

    private static KafkaProducer<String, String> producer;
    private static KafkaConsumer<String, String> readings;
    private static final List<ConsumerRecord<String, String>> received = new ArrayList<>();

    @BeforeAll
    static void connect() {
        producer = new KafkaProducer<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class));
        readings = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "test-readings",
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.METADATA_MAX_AGE_CONFIG, 500,
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class));
        readings.subscribe(List.of(ReadingPublisher.TOPIC));
    }

    @AfterAll
    static void close() {
        producer.close();
        readings.close();
    }

    @Test
    void publishesOneReadingPerActiveRoomAndTick() throws Exception {
        UUID attendRoom = UUID.randomUUID();
        UUID noShowRoom = UUID.randomUUID();
        UUID emptyRoom = UUID.randomUUID();
        sendRoom("ROOM_CREATED", attendRoom, 30);
        sendRoom("ROOM_CREATED", noShowRoom, 30);
        sendRoom("ROOM_CREATED", emptyRoom, 30);
        Instant now = Instant.now();
        sendBooking(attendRoom, "Demo [attend]", now.minusSeconds(60), now.plusSeconds(3600));
        sendBooking(noShowRoom, "Demo [no-show]", now.minusSeconds(60), now.plusSeconds(3600));

        try (ConfigurableApplicationContext ignored = new SpringApplicationBuilder(SimulatorApplication.class)
                .run("--spring.kafka.bootstrap-servers=" + kafka.getBootstrapServers(), "--server.port=0",
                        "--simulator.interval=PT1S")) {

            // Three complete ticks with three readings each. The newest tick may still be arriving
            // (its readings sit on different partitions), so only finished ticks are checked.
            await().atMost(TIMEOUT).until(() -> completeTicks(Set.of(attendRoom, noShowRoom, emptyRoom)) >= 3);
            Map<Instant, List<JsonNode>> byTick = finishedTicks();
            assertThat(byTick.values()).allSatisfy(tick -> assertThat(tick).hasSize(3));

            JsonNode reading = byTick.values().iterator().next().getFirst();
            assertThat(fieldNames(reading)).isEqualTo(fieldNames(JSON.readTree(contract("sensor-reading.json"))));
            assertThat(reading.get("eventType").asString()).isEqualTo("SENSOR_READING");

            assertThat(countsOf(attendRoom)).allSatisfy(count -> assertThat(count).isBetween(21, 30));
            assertThat(countsOf(noShowRoom)).containsOnly(0);
            assertThat(received).allSatisfy(r ->
                    assertThat(r.key()).isEqualTo(JSON.readTree(r.value()).get("roomId").asString()));

            // A new room gets readings, a deleted room stops getting them.
            UUID newRoom = UUID.randomUUID();
            sendRoom("ROOM_CREATED", newRoom, 10);
            sendRoom("ROOM_DELETED", emptyRoom, 30);
            await().atMost(TIMEOUT).until(() -> completeTicks(Set.of(attendRoom, noShowRoom, newRoom)) >= 2);
            Map<Instant, List<JsonNode>> finished = finishedTicks();
            Instant lastFinished = finished.keySet().stream().max(Instant::compareTo).orElseThrow();
            assertThat(finished.get(lastFinished)).extracting(r -> r.get("roomId").asString())
                    .containsExactlyInAnyOrder(attendRoom.toString(), noShowRoom.toString(), newRoom.toString());
        }
    }

    /** Ticks whose readings cover exactly the given rooms. */
    private static long completeTicks(Set<UUID> rooms) {
        Set<String> expected = rooms.stream().map(UUID::toString).collect(Collectors.toSet());
        return readingsByTick().values().stream()
                .map(tick -> tick.stream().map(r -> r.get("roomId").asString()).collect(Collectors.toSet()))
                .filter(expected::equals)
                .count();
    }

    /** All ticks except the newest one, which may not have all its readings yet. */
    private static Map<Instant, List<JsonNode>> finishedTicks() {
        Map<Instant, List<JsonNode>> ticks = new HashMap<>(readingsByTick());
        ticks.keySet().stream().max(Instant::compareTo).ifPresent(ticks::remove);
        return ticks;
    }

    private static Map<Instant, List<JsonNode>> readingsByTick() {
        readings.poll(Duration.ofMillis(200)).forEach(received::add);
        return received.stream().map(r -> JSON.readTree(r.value()))
                .collect(Collectors.groupingBy(r -> Instant.parse(r.get("timestamp").asString())));
    }

    private static List<Integer> countsOf(UUID roomId) {
        return received.stream().map(r -> JSON.readTree(r.value()))
                .filter(r -> r.get("roomId").asString().equals(roomId.toString()))
                .map(r -> r.get("peopleCount").asInt()).toList();
    }

    private static Set<String> fieldNames(JsonNode node) {
        return Set.copyOf(node.propertyNames());
    }

    private static void sendRoom(String eventType, UUID roomId, int capacity) throws Exception {
        send("catalog.rooms", roomId, """
                {"eventId":"%s","eventType":"%s","timestamp":"2026-12-09T08:00:00Z",
                 "room":{"id":"%s","buildingId":"%s","name":"Test room","capacity":%d,
                         "type":"MEETING","equipment":[]}}"""
                .formatted(UUID.randomUUID(), eventType, roomId, UUID.randomUUID(), capacity));
    }

    private static void sendBooking(UUID roomId, String title, Instant start, Instant end) throws Exception {
        send("bookings.events", roomId, """
                {"eventId":"%s","eventType":"BOOKING_CREATED","timestamp":"2026-12-09T08:00:00Z",
                 "booking":{"id":"%s","roomId":"%s","organizer":"ada.lovelace@campus.example","title":"%s",
                            "start":"%s","end":"%s","expectedAttendees":30,"status":"CONFIRMED",
                            "createdAt":"2026-12-09T08:00:00Z"}}"""
                .formatted(UUID.randomUUID(), UUID.randomUUID(), roomId, title, start, end));
    }

    private static void send(String topic, UUID key, String value) throws Exception {
        producer.send(new ProducerRecord<>(topic, key.toString(), value)).get();
    }

    private static String contract(String file) throws Exception {
        return Files.readString(Path.of("../contracts/events", file));
    }
}

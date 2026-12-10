package it.lap.roomflow.simulator.reading;

import it.lap.roomflow.simulator.SimulatorApplication;
import it.lap.roomflow.simulator.TestcontainersConfiguration;
import org.apache.kafka.clients.consumer.ConsumerConfig;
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

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The demo history's past readings through the running simulator and a real broker
 * (docs/services/simulator.md#stretch-demo-history): {@code ReadingPublisher.tick()} publishes them for an ended
 * {@code [history]} booking that is {@code CHECKED_IN}, not for a {@code [history]} no-show or an ordinary booking,
 * and a restart publishes the same event ids again.
 */
@Testcontainers
class HistoryBackfillPublishTests {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final UUID HISTORY_ROOM = UUID.fromString("00000000-0000-4000-b000-000000000001");
    private static final UUID NO_SHOW_ROOM = UUID.fromString("00000000-0000-4000-b000-000000000002");
    private static final UUID LIVE_ROOM = UUID.fromString("00000000-0000-4000-b000-000000000003");

    @Container
    static final KafkaContainer kafka = new KafkaContainer(TestcontainersConfiguration.KAFKA_IMAGE);

    private static KafkaProducer<String, String> producer;
    private static KafkaConsumer<String, String> readings;
    private static final List<JsonNode> received = new ArrayList<>();

    @BeforeAll
    static void connect() {
        producer = new KafkaProducer<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class));
        readings = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "test-history-readings",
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
    void publishesPastReadingsOnlyForCheckedInHistoryBookingsAndTheSameIdsAfterARestart() throws Exception {
        Instant start = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(Duration.ofDays(2));
        Instant end = start.plus(Duration.ofMinutes(2));
        for (UUID room : List.of(HISTORY_ROOM, NO_SHOW_ROOM, LIVE_ROOM)) {
            sendRoom(room);
        }
        sendBooking(HISTORY_ROOM, "Study Group [history]", "CHECKED_IN", start, end);
        sendBooking(NO_SHOW_ROOM, "Study Group [history]", "NO_SHOW", start, end);
        sendBooking(LIVE_ROOM, "Study Group", "CHECKED_IN", start, end);

        Set<String> firstRun = historyIdsOfOneRun(start, end);
        // One reading per second of the 2-minute slot, or of the part of it that was in use.
        assertThat(firstRun).hasSizeBetween(60, 120);
        assertThat(pastReadings(start, end)).allSatisfy(reading ->
                assertThat(reading.get("roomId").asString()).isEqualTo(HISTORY_ROOM.toString()));

        received.clear();
        assertThat(historyIdsOfOneRun(start, end)).as("after a restart").isEqualTo(firstRun);
    }

    /** Starts the simulator, waits until it has published the past readings, and returns their event ids. */
    private static Set<String> historyIdsOfOneRun(Instant start, Instant end) {
        try (ConfigurableApplicationContext ignored = new SpringApplicationBuilder(SimulatorApplication.class)
                .run("--spring.kafka.bootstrap-servers=" + kafka.getBootstrapServers(), "--server.port=0",
                        "--simulator.interval=PT1S")) {
            await().atMost(TIMEOUT).until(() -> {
                readings.poll(Duration.ofMillis(200)).forEach(r -> received.add(JSON.readTree(r.value())));
                return pastReadings(start, end).size() >= 60
                        && received.stream().anyMatch(r -> r.get("roomId").asString().equals(LIVE_ROOM.toString())
                        && !timestamp(r).isBefore(end));
            });
            return pastReadings(start, end).stream().map(r -> r.get("eventId").asString())
                    .collect(Collectors.toSet());
        }
    }

    private static List<JsonNode> pastReadings(Instant start, Instant end) {
        return received.stream().filter(r -> !timestamp(r).isBefore(start) && timestamp(r).isBefore(end)).toList();
    }

    private static Instant timestamp(JsonNode reading) {
        return Instant.parse(reading.get("timestamp").asString());
    }

    private static void sendRoom(UUID roomId) throws Exception {
        send("catalog.rooms", roomId, """
                {"eventId":"%s","eventType":"ROOM_CREATED","timestamp":"2026-12-09T08:00:00Z",
                 "room":{"id":"%s","buildingId":"%s","name":"Test room","capacity":10,
                         "type":"MEETING","equipment":[]}}"""
                .formatted(UUID.randomUUID(), roomId, UUID.randomUUID()));
    }

    private static void sendBooking(UUID roomId, String title, String status, Instant start, Instant end)
            throws Exception {
        send("bookings.events", roomId, """
                {"eventId":"%s","eventType":"BOOKING_CREATED","timestamp":"%s",
                 "booking":{"id":"%s","roomId":"%s","organizer":"ada.lovelace@campus.example","title":"%s",
                            "start":"%s","end":"%s","expectedAttendees":5,"status":"%s","createdAt":"%s"}}"""
                .formatted(UUID.randomUUID(), start.minus(Duration.ofDays(1)), UUID.randomUUID(), roomId, title,
                        start, end, status, start.minus(Duration.ofDays(1))));
    }

    private static void send(String topic, UUID key, String value) throws Exception {
        producer.send(new ProducerRecord<>(topic, key.toString(), value)).get();
    }
}

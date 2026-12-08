package it.lap.roomflow.simulator.state;

import it.lap.roomflow.simulator.SimulatorApplication;
import it.lap.roomflow.simulator.TestcontainersConfiguration;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Starts the simulator twice against the same broker, as {@code docker compose restart
 * sensor-simulator} does, and checks that the second run rebuilds the full state from the topics.
 */
@Testcontainers
class StateRebuildTests {

    private static final String ROOM_ID = "00000000-0000-4000-a000-000000000101";
    private static final String BOOKING_ID = "7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    // Own container instead of the TestcontainersConfiguration bean: the broker must outlive both
    // application contexts, as it does across a real restart.
    @Container
    static final KafkaContainer kafka = new KafkaContainer(TestcontainersConfiguration.KAFKA_IMAGE);

    private static KafkaProducer<String, String> producer;

    @BeforeAll
    static void createProducer() {
        producer = new KafkaProducer<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class));
    }

    @AfterAll
    static void closeProducer() {
        producer.close();
    }

    @Test
    void rebuildsStateAfterRestart() {
        String otherRoomId = UUID.randomUUID().toString();
        send("catalog.rooms", ROOM_ID, SimulationStateTests.contract("room-created.json"));
        send("bookings.events", ROOM_ID, SimulationStateTests.contract("booking-created.json"));

        try (ConfigurableApplicationContext first = startSimulator(kafka)) {
            SimulationState state = first.getBean(SimulationState.class);
            await().atMost(TIMEOUT).until(() -> first.getBean(StartupCatchUp.class).isCaughtUp());
            assertThat(state.activeRooms()).extracting(Room::id).containsExactly(UUID.fromString(ROOM_ID));
            assertThat(state.booking(UUID.fromString(BOOKING_ID))).isPresent();

            // Changes while running are applied live.
            send("bookings.events", ROOM_ID, SimulationStateTests.contract("booking-checked-in.json"));
            await().atMost(TIMEOUT).untilAsserted(() -> assertThat(bookingStatus(state))
                    .isEqualTo(BookingStatus.CHECKED_IN));
        }

        // Changes while the simulator is down.
        send("catalog.rooms", ROOM_ID, SimulationStateTests.contract("room-deleted.json"));
        send("catalog.rooms", otherRoomId, """
                {"eventId":"%s","eventType":"ROOM_CREATED","timestamp":"2026-12-09T09:00:00Z",
                 "room":{"id":"%s","buildingId":"00000000-0000-4000-a000-0000000000b1","name":"B-201",
                         "capacity":30,"type":"MEETING","equipment":[]}}"""
                .formatted(UUID.randomUUID(), otherRoomId));

        try (ConfigurableApplicationContext second = startSimulator(kafka)) {
            SimulationState state = second.getBean(SimulationState.class);
            await().atMost(TIMEOUT).until(() -> second.getBean(StartupCatchUp.class).isCaughtUp());
            assertThat(state.activeRooms()).containsExactly(new Room(UUID.fromString(otherRoomId), 30, false));
            assertThat(state.room(UUID.fromString(ROOM_ID))).hasValueSatisfying(r -> assertThat(r.deleted()).isTrue());
            assertThat(bookingStatus(state)).isEqualTo(BookingStatus.CHECKED_IN);
        }
    }

    private static BookingStatus bookingStatus(SimulationState state) {
        return state.booking(UUID.fromString(BOOKING_ID)).orElseThrow().status();
    }

    private static void send(String topic, String key, String value) {
        try {
            producer.send(new ProducerRecord<>(topic, key, value)).get();
        } catch (Exception e) {
            throw new IllegalStateException("Could not send test event to " + topic, e);
        }
    }

    static ConfigurableApplicationContext startSimulator(KafkaContainer kafka, String... extraArgs) {
        List<String> args = new ArrayList<>(List.of(
                "--spring.kafka.bootstrap-servers=" + kafka.getBootstrapServers(), "--server.port=0"));
        args.addAll(List.of(extraArgs));
        // Command-line args, because default properties would lose against application.yaml.
        return new SpringApplicationBuilder(SimulatorApplication.class).run(args.toArray(String[]::new));
    }
}

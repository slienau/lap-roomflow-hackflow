package it.lap.roomflow.booking.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import it.lap.roomflow.booking.TestcontainersConfiguration;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * The sensors.occupancy listener end to end against real Kafka and PostgreSQL: a reading checks a booking in, and a
 * reading that breaks the contract goes to {@code sensors.occupancy.DLT} (docs/events.md#consumer-rules, rule 4).
 * Every test uses its own room id as key.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "roomflow.kafka.retry-backoff=PT0.1S")
class SensorReadingListenerTests {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final String DLT = SensorReadingListener.TOPIC + ".DLT";

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private ConsumerFactory<String, String> consumerFactory;

    @Autowired
    private RoomLastReadings lastReadings;

    @Autowired
    private JdbcClient jdbc;

    private Consumer<String, String> deadLetters;

    @BeforeEach
    void subscribeToDeadLetters() {
        Properties overrides = new Properties();
        // The DLT is auto-created by the first dead letter in this broker; refresh metadata quickly to see it.
        overrides.put(ConsumerConfig.METADATA_MAX_AGE_CONFIG, "500");
        deadLetters = consumerFactory.createConsumer("test-dlt-reader-" + UUID.randomUUID(), null, null, overrides);
        deadLetters.subscribe(List.of(DLT));
    }

    @AfterEach
    void closeConsumer() {
        deadLetters.close();
    }

    @Test
    void readingFromTopicChecksBookingIn() throws Exception {
        UUID roomId = UUID.randomUUID();
        Instant start = Instant.parse("2026-12-09T10:00:00Z");
        UUID bookingId = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO booking (id, room_id, organizer, title, start_at, end_at, expected_attendees, status,
                                     created_at, updated_at)
                VALUES (?, ?, 'ada.lovelace@campus.example', 'Lecture', ?, ?, 10, 'CONFIRMED', ?, ?)
                """).params(bookingId, roomId, Timestamp.from(start), Timestamp.from(start.plusSeconds(3600)),
                Timestamp.from(start.minusSeconds(3600)), Timestamp.from(start.minusSeconds(3600))).update();

        kafkaTemplate.send(SensorReadingListener.TOPIC, roomId.toString(),
                SensorReadingServiceTests.reading(roomId, start.plusSeconds(30), 8)).get();

        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(
                jdbc.sql("SELECT status FROM booking WHERE id = ?").param(bookingId).query(String.class).single())
                .isEqualTo("CHECKED_IN"));
        assertThat(lastReadings.latest(roomId)).contains(start.plusSeconds(30));
    }

    @Test
    void readingThatBreaksTheContractIsDeadLettered() throws Exception {
        UUID roomId = UUID.randomUUID();
        String invalid = SensorReadingServiceTests.reading(roomId, Instant.parse("2026-12-09T10:00:00Z"), -1);

        kafkaTemplate.send(SensorReadingListener.TOPIC, roomId.toString(), invalid).get();

        List<ConsumerRecord<String, String>> received = new ArrayList<>();
        await().atMost(TIMEOUT).untilAsserted(() -> {
            deadLetters.poll(Duration.ofMillis(200)).forEach(received::add);
            assertThat(received).anySatisfy(record -> {
                assertThat(record.key()).isEqualTo(roomId.toString());
                assertThat(record.value()).isEqualTo(invalid);
            });
        });
        assertThat(lastReadings.latest(roomId)).isEmpty();
    }
}

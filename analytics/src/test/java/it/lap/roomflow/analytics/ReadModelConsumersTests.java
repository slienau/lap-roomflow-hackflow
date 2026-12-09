package it.lap.roomflow.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import it.lap.roomflow.analytics.booking.BookingEvent;
import it.lap.roomflow.analytics.booking.BookingReadModelService;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "roomflow.kafka.retry-backoff=PT0.05S")
class ReadModelConsumersTests {

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private KafkaContainer kafkaContainer;

    @MockitoSpyBean
    private BookingReadModelService bookingReadModelService;

    @MockitoSpyBean
    private JsonMapper jsonMapper;

    @Test
    void consumesAllThreeTopicsAndIgnoresDuplicateDeliveries() throws IOException {
        String roomJson = EventContractTests.readContract("room-created.json");
        String bookingJson = EventContractTests.readContract("booking-created.json");
        String sensorJson = EventContractTests.readContract("sensor-reading.json");

        UUID contractRoomId = UUID.fromString("00000000-0000-4000-a000-000000000101");
        UUID contractBookingId = UUID.fromString("7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d");
        UUID contractSensorEventId = UUID.fromString("c4e8a2f6-0b1d-4e3f-8a5c-7d9e1f3a5b01");

        kafkaTemplate.send("catalog.rooms", contractRoomId.toString(), roomJson);
        kafkaTemplate.send("bookings.events", contractRoomId.toString(), bookingJson);
        kafkaTemplate.send("sensors.occupancy", contractRoomId.toString(), sensorJson);

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(countById("room", "id", contractRoomId)).isEqualTo(1);
            assertThat(countById("booking", "id", contractBookingId)).isEqualTo(1);
            assertThat(countById("occupancy_reading", "event_id", contractSensorEventId)).isEqualTo(1);
            assertThat(countById("room_current_occupancy", "room_id", contractRoomId)).isEqualTo(1);
        });

        // Re-deliver the exact same 3 events, plus a sentinel room event on the same key to confirm processing moved past them.
        UUID sentinelEventId = UUID.randomUUID();
        UUID sentinelRoomId = UUID.randomUUID();
        kafkaTemplate.send("catalog.rooms", contractRoomId.toString(), roomJson);
        kafkaTemplate.send("bookings.events", contractRoomId.toString(), bookingJson);
        kafkaTemplate.send("sensors.occupancy", contractRoomId.toString(), sensorJson);
        kafkaTemplate.send("catalog.rooms", contractRoomId.toString(), roomCreatedJson(sentinelEventId, sentinelRoomId, "Sentinel Room"));

        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(countById("processed_event", "event_id", sentinelEventId)).isEqualTo(1));

        assertThat(countById("room", "id", contractRoomId)).isEqualTo(1);
        assertThat(countById("booking", "id", contractBookingId)).isEqualTo(1);
        assertThat(countById("occupancy_reading", "event_id", contractSensorEventId)).isEqualTo(1);
        Integer peopleCount = jdbc.sql("SELECT people_count FROM room_current_occupancy WHERE room_id = :id")
                .param("id", contractRoomId)
                .query(Integer.class)
                .single();
        assertThat(peopleCount).isEqualTo(74);
    }

    @Test
    void toleratesOutOfOrderEventsAcrossTopics() {
        UUID roomId = UUID.randomUUID();
        UUID buildingId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        UUID bookingEventId = UUID.randomUUID();
        UUID sensorEventId = UUID.randomUUID();
        UUID roomEventId = UUID.randomUUID();

        // Booking and sensor reading arrive before the room exists in the read model.
        kafkaTemplate.send("bookings.events", roomId.toString(),
                bookingCreatedJson(bookingEventId, bookingId, roomId));
        kafkaTemplate.send("sensors.occupancy", roomId.toString(),
                sensorReadingJson(sensorEventId, roomId, 18));

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(countById("booking", "id", bookingId)).isEqualTo(1);
            assertThat(countById("occupancy_reading", "event_id", sensorEventId)).isEqualTo(1);
            assertThat(countById("room_current_occupancy", "room_id", roomId)).isEqualTo(1);
        });

        kafkaTemplate.send("catalog.rooms", roomId.toString(), """
                {
                  "eventId": "%s",
                  "eventType": "ROOM_CREATED",
                  "timestamp": "2026-12-09T08:00:00Z",
                  "room": {
                    "id": "%s",
                    "buildingId": "%s",
                    "name": "Out-of-Order Room",
                    "capacity": 30,
                    "type": "LAB",
                    "equipment": ["whiteboard"]
                  }
                }
                """.formatted(roomEventId, roomId, buildingId));

        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(countById("room", "id", roomId)).isEqualTo(1));
    }

    @Test
    void deadLettersInvalidJsonWithoutRetriesAndContinues() {
        UUID roomId = UUID.randomUUID();
        UUID validBookingId = UUID.randomUUID();
        UUID validEventId = UUID.randomUUID();
        String malformedPayload = "{not-valid-json-" + UUID.randomUUID();

        kafkaTemplate.send("bookings.events", roomId.toString(), malformedPayload);
        kafkaTemplate.send("bookings.events", roomId.toString(),
                bookingCreatedJson(validEventId, validBookingId, roomId));

        List<ConsumerRecord<String, String>> dltRecords = pollDlt("bookings.events.DLT", malformedPayload);
        assertThat(dltRecords).anySatisfy(record -> {
            assertThat(record.key()).isEqualTo(roomId.toString());
            assertThat(record.value()).isEqualTo(malformedPayload);
        });
        verify(jsonMapper, times(1)).readValue(malformedPayload, BookingEvent.class);

        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(countById("booking", "id", validBookingId)).isEqualTo(1));
    }

    @Test
    void retriesListenerFailureThreeTimesThenDeadLettersAndContinues() {
        UUID roomId = UUID.randomUUID();
        UUID failingEventId = UUID.randomUUID();
        UUID failingBookingId = UUID.randomUUID();
        UUID nextEventId = UUID.randomUUID();
        UUID nextBookingId = UUID.randomUUID();

        doThrow(new RuntimeException("Simulated transient DB failure"))
                .when(bookingReadModelService)
                .handle(argThat(event -> failingEventId.equals(event.eventId())));

        String failingPayload = bookingCreatedJson(failingEventId, failingBookingId, roomId);
        kafkaTemplate.send("bookings.events", roomId.toString(), failingPayload);
        kafkaTemplate.send("bookings.events", roomId.toString(),
                bookingCreatedJson(nextEventId, nextBookingId, roomId));

        List<ConsumerRecord<String, String>> dltRecords = pollDlt("bookings.events.DLT", failingPayload);
        assertThat(dltRecords).anySatisfy(record -> {
            assertThat(record.key()).isEqualTo(roomId.toString());
            assertThat(record.value()).isEqualTo(failingPayload);
        });

        verify(bookingReadModelService, times(3))
                .handle(argThat(event -> failingEventId.equals(event.eventId())));

        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(countById("booking", "id", nextBookingId)).isEqualTo(1));
        assertThat(countById("booking", "id", failingBookingId)).isZero();
    }

    private int countById(String table, String column, UUID id) {
        return jdbc.sql("SELECT COUNT(*) FROM " + table + " WHERE " + column + " = :id")
                .param("id", id)
                .query(Integer.class)
                .single();
    }

    private List<ConsumerRecord<String, String>> pollDlt(String dltTopic, String expectedValue) {
        Map<String, Object> props = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "dlt-verifier-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<ConsumerRecord<String, String>> collected = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(dltTopic));
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(200));
                records.forEach(collected::add);
                assertThat(collected).anyMatch(r -> expectedValue.equals(r.value()));
            });
        }
        return collected;
    }

    private static String roomCreatedJson(UUID eventId, UUID roomId, String name) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "ROOM_CREATED",
                  "timestamp": "2026-12-09T08:00:00Z",
                  "room": {
                    "id": "%s",
                    "buildingId": "00000000-0000-4000-a000-0000000000b1",
                    "name": "%s",
                    "capacity": 20,
                    "type": "MEETING",
                    "equipment": []
                  }
                }
                """.formatted(eventId, roomId, name);
    }

    private static String bookingCreatedJson(UUID eventId, UUID bookingId, UUID roomId) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "BOOKING_CREATED",
                  "timestamp": "2026-12-09T08:15:00Z",
                  "booking": {
                    "id": "%s",
                    "roomId": "%s",
                    "organizer": "ada.lovelace@campus.example",
                    "title": "Analytics Integration Check",
                    "start": "2026-12-09T10:00:00Z",
                    "end": "2026-12-09T11:30:00Z",
                    "expectedAttendees": 10,
                    "status": "CONFIRMED",
                    "createdAt": "2026-12-09T08:15:00Z"
                  }
                }
                """.formatted(eventId, bookingId, roomId);
    }

    private static String sensorReadingJson(UUID eventId, UUID roomId, int peopleCount) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "SENSOR_READING",
                  "timestamp": "2026-12-09T10:02:30Z",
                  "roomId": "%s",
                  "peopleCount": %d
                }
                """.formatted(eventId, roomId, peopleCount);
    }
}

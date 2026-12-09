package it.lap.roomflow.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import it.lap.roomflow.notification.room.RoomEvent;
import it.lap.roomflow.notification.room.RoomReplicaService;
import it.lap.roomflow.notification.room.RoomRepository;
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
class RoomReplicaTests {

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private KafkaContainer kafkaContainer;

    @MockitoSpyBean
    private RoomReplicaService roomReplicaService;

    @MockitoSpyBean
    private JsonMapper jsonMapper;

    @Test
    void createsUpdatesAndDeletesRoomWhilePreservingNameLookup() {
        UUID roomId = UUID.randomUUID();

        kafkaTemplate.send("catalog.rooms", roomId.toString(),
                roomJson(UUID.randomUUID(), "ROOM_CREATED", "2026-12-09T08:00:00Z", roomId, "B-201 Seminar"));

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(roomRepository.findNameById(roomId)).contains("B-201 Seminar");
            assertThat(isRoomDeleted(roomId)).isFalse();
        });

        kafkaTemplate.send("catalog.rooms", roomId.toString(),
                roomJson(UUID.randomUUID(), "ROOM_UPDATED", "2026-12-09T08:30:00Z", roomId, "B-201 Lab"));

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(roomRepository.findNameById(roomId)).contains("B-201 Lab");
            assertThat(isRoomDeleted(roomId)).isFalse();
        });

        kafkaTemplate.send("catalog.rooms", roomId.toString(),
                roomJson(UUID.randomUUID(), "ROOM_DELETED", "2026-12-09T09:00:00Z", roomId, "B-201 Lab"));

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(isRoomDeleted(roomId)).isTrue();
            assertThat(roomRepository.findNameById(roomId)).contains("B-201 Lab");
        });
    }

    @Test
    void skipsDuplicateRoomEvent() {
        UUID roomId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        String payload = roomJson(eventId, "ROOM_CREATED", "2026-12-09T08:00:00Z", roomId, "Original Name");

        kafkaTemplate.send("catalog.rooms", roomId.toString(), payload);

        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(countById("room", "id", roomId)).isEqualTo(1));

        jdbc.sql("UPDATE room SET name = :name WHERE id = :id")
                .param("name", "Modified In DB")
                .param("id", roomId)
                .update();

        UUID sentinelEventId = UUID.randomUUID();
        UUID sentinelRoomId = UUID.randomUUID();
        kafkaTemplate.send("catalog.rooms", roomId.toString(), payload);
        kafkaTemplate.send("catalog.rooms", roomId.toString(),
                roomJson(sentinelEventId, "ROOM_CREATED", "2026-12-09T08:05:00Z", sentinelRoomId, "Sentinel Room"));

        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(countById("processed_event", "event_id", sentinelEventId)).isEqualTo(1));

        assertThat(countById("processed_event", "event_id", eventId)).isEqualTo(1);
        assertThat(roomRepository.findNameById(roomId)).contains("Modified In DB");
    }

    @Test
    void deadLettersInvalidJsonWithoutRetriesAndContinues() {
        UUID roomId = UUID.randomUUID();
        UUID validEventId = UUID.randomUUID();
        String malformedPayload = "{not-valid-json-" + UUID.randomUUID();

        kafkaTemplate.send("catalog.rooms", roomId.toString(), malformedPayload);
        kafkaTemplate.send("catalog.rooms", roomId.toString(),
                roomJson(validEventId, "ROOM_CREATED", "2026-12-09T08:00:00Z", roomId, "Valid Room"));

        List<ConsumerRecord<String, String>> dltRecords = pollDlt("catalog.rooms.DLT", malformedPayload);
        assertThat(dltRecords).anySatisfy(record -> {
            assertThat(record.key()).isEqualTo(roomId.toString());
            assertThat(record.value()).isEqualTo(malformedPayload);
        });
        verify(jsonMapper, times(1)).readValue(malformedPayload, RoomEvent.class);

        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(roomRepository.findNameById(roomId)).contains("Valid Room"));
    }

    @Test
    void retriesContractViolationThreeTimesThenDeadLetters() {
        UUID roomId = UUID.randomUUID();
        UUID invalidEventId = UUID.randomUUID();
        String invalidPayload = roomJsonWithCapacity(
                invalidEventId, "ROOM_CREATED", "2026-12-09T08:00:00Z", roomId, "Invalid Room", 0);

        kafkaTemplate.send("catalog.rooms", roomId.toString(), invalidPayload);

        List<ConsumerRecord<String, String>> dltRecords = pollDlt("catalog.rooms.DLT", invalidPayload);
        assertThat(dltRecords).anySatisfy(record -> {
            assertThat(record.key()).isEqualTo(roomId.toString());
            assertThat(record.value()).isEqualTo(invalidPayload);
        });
        verify(jsonMapper, times(3)).readValue(invalidPayload, RoomEvent.class);
        assertThat(countById("processed_event", "event_id", invalidEventId)).isZero();
        assertThat(countById("room", "id", roomId)).isZero();
    }

    @Test
    void deadLettersUnknownEventTypeWithoutRetries() {
        UUID roomId = UUID.randomUUID();
        UUID unknownEventId = UUID.randomUUID();
        String unknownTypePayload = roomJson(
                unknownEventId, "ROOM_UNKNOWN", "2026-12-09T08:00:00Z", roomId, "Unknown Type Room");

        kafkaTemplate.send("catalog.rooms", roomId.toString(), unknownTypePayload);

        List<ConsumerRecord<String, String>> dltRecords = pollDlt("catalog.rooms.DLT", unknownTypePayload);
        assertThat(dltRecords).anySatisfy(record -> {
            assertThat(record.key()).isEqualTo(roomId.toString());
            assertThat(record.value()).isEqualTo(unknownTypePayload);
        });
        verify(jsonMapper, times(1)).readValue(unknownTypePayload, RoomEvent.class);
        assertThat(countById("processed_event", "event_id", unknownEventId)).isZero();
    }

    @Test
    void ignoresStaleRoomEventArrivingAfterNewerOne() {
        UUID roomId = UUID.randomUUID();
        UUID newerEventId = UUID.randomUUID();
        UUID olderEventId = UUID.randomUUID();
        UUID sentinelEventId = UUID.randomUUID();

        kafkaTemplate.send("catalog.rooms", roomId.toString(),
                roomJson(newerEventId, "ROOM_UPDATED", "2026-12-09T09:00:00Z", roomId, "Newer Name"));

        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(roomRepository.findNameById(roomId)).contains("Newer Name"));

        kafkaTemplate.send("catalog.rooms", roomId.toString(),
                roomJson(olderEventId, "ROOM_UPDATED", "2026-12-09T08:00:00Z", roomId, "Older Name"));
        kafkaTemplate.send("catalog.rooms", roomId.toString(),
                roomJson(sentinelEventId, "ROOM_CREATED", "2026-12-09T09:05:00Z", UUID.randomUUID(), "Sentinel"));

        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(countById("processed_event", "event_id", sentinelEventId)).isEqualTo(1));

        assertThat(roomRepository.findNameById(roomId)).contains("Newer Name");
    }

    @Test
    void createsDeletedRowWhenRoomDeletedArrivesForUnknownRoom() {
        UUID roomId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();

        kafkaTemplate.send("catalog.rooms", roomId.toString(),
                roomJson(eventId, "ROOM_DELETED", "2026-12-09T09:00:00Z", roomId, "Ghost Room"));

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(countById("room", "id", roomId)).isEqualTo(1);
            assertThat(isRoomDeleted(roomId)).isTrue();
            assertThat(roomRepository.findNameById(roomId)).contains("Ghost Room");
        });
    }

    @Test
    void retriesListenerFailureThreeTimesThenDeadLettersAndContinues() {
        UUID failingRoomId = UUID.randomUUID();
        UUID failingEventId = UUID.randomUUID();
        UUID nextRoomId = UUID.randomUUID();
        UUID nextEventId = UUID.randomUUID();

        doThrow(new RuntimeException("Simulated transient DB failure"))
                .when(roomReplicaService)
                .handle(argThat(event -> failingEventId.equals(event.eventId())));

        String failingPayload = roomJson(
                failingEventId, "ROOM_CREATED", "2026-12-09T08:00:00Z", failingRoomId, "Failing Room");
        kafkaTemplate.send("catalog.rooms", failingRoomId.toString(), failingPayload);
        kafkaTemplate.send("catalog.rooms", failingRoomId.toString(),
                roomJson(nextEventId, "ROOM_CREATED", "2026-12-09T08:05:00Z", nextRoomId, "Recovered Room"));

        List<ConsumerRecord<String, String>> dltRecords = pollDlt("catalog.rooms.DLT", failingPayload);
        assertThat(dltRecords).anySatisfy(record -> {
            assertThat(record.key()).isEqualTo(failingRoomId.toString());
            assertThat(record.value()).isEqualTo(failingPayload);
        });

        verify(roomReplicaService, times(3))
                .handle(argThat(event -> failingEventId.equals(event.eventId())));

        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(roomRepository.findNameById(nextRoomId)).contains("Recovered Room"));
        assertThat(countById("room", "id", failingRoomId)).isZero();
    }

    private boolean isRoomDeleted(UUID roomId) {
        return Boolean.TRUE.equals(jdbc.sql("SELECT deleted FROM room WHERE id = :id")
                .param("id", roomId)
                .query(Boolean.class)
                .single());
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

    private static String roomJson(UUID eventId, String eventType, String timestamp, UUID roomId, String name) {
        return roomJsonWithCapacity(eventId, eventType, timestamp, roomId, name, 20);
    }

    private static String roomJsonWithCapacity(
            UUID eventId, String eventType, String timestamp, UUID roomId, String name, int capacity) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "%s",
                  "timestamp": "%s",
                  "room": {
                    "id": "%s",
                    "buildingId": "00000000-0000-4000-a000-0000000000b1",
                    "name": "%s",
                    "capacity": %d,
                    "type": "MEETING",
                    "equipment": []
                  }
                }
                """.formatted(eventId, eventType, timestamp, roomId, name, capacity);
    }
}

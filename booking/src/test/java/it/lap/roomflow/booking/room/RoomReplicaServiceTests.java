package it.lap.roomflow.booking.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import it.lap.roomflow.booking.TestcontainersConfiguration;
import it.lap.roomflow.booking.kafka.InvalidEventException;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/** Applies the contract examples against a real PostgreSQL (docs/events.md#consumer-rules). */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class RoomReplicaServiceTests {

    @Autowired
    private RoomReplicaService service;

    @Autowired
    private RoomReplicaRepository rooms;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void cleanDatabase() {
        jdbc.sql("DELETE FROM room_replica").update();
        jdbc.sql("DELETE FROM processed_event").update();
    }

    @Test
    void storesCreatedRoom() {
        service.apply(event("room-created.json"));

        RoomReplica room = replica();
        assertThat(room.getCapacity()).isEqualTo(120);
        assertThat(room.getName()).isEqualTo("A-101 Lecture Hall");
        assertThat(room.getType()).isEqualTo(RoomType.LECTURE);
        assertThat(room.isDeleted()).isFalse();
        assertThat(room.getUpdatedAt()).isEqualTo(Instant.parse("2026-12-09T08:00:00Z"));
    }

    @Test
    void appliesLatestSnapshot() {
        service.apply(event("room-created.json"));
        service.apply(event("room-updated.json"));

        assertThat(replica().getCapacity()).isEqualTo(100);
        assertThat(replica().getUpdatedAt()).isEqualTo(Instant.parse("2026-12-09T08:30:00Z"));
    }

    @Test
    void marksDeletedRoomAndKeepsIt() {
        service.apply(event("room-created.json"));
        service.apply(event("room-deleted.json"));

        assertThat(replica().isDeleted()).isTrue();
    }

    @Test
    void storesDeletedRoomItNeverSaw() {
        service.apply(event("room-deleted.json"));

        assertThat(replica().isDeleted()).isTrue();
        assertThat(replica().getCapacity()).isEqualTo(100);
    }

    @Test
    void skipsDuplicateEvent() {
        service.apply(event("room-created.json"));
        // Same eventId with a newer snapshot: only the dedup stops it, the stale check would let it through.
        service.apply(event(ContractExamples.read("room-updated.json")
                .replace("3f6c1e2a-8b1d-4c39-9a51-0c2f7d1e5a02", "3f6c1e2a-8b1d-4c39-9a51-0c2f7d1e5a01")));

        assertThat(replica().getCapacity()).isEqualTo(120);
        assertThat(processedEventCount()).isEqualTo(1);
    }

    @Test
    void skipsSameEventDeliveredTwice() {
        service.apply(event("room-created.json"));
        service.apply(event("room-created.json"));

        assertThat(replica().getCapacity()).isEqualTo(120);
        assertThat(processedEventCount()).isEqualTo(1);
    }

    @Test
    void keepsDeletionAgainstUpdateFromSameInstant() {
        service.apply(event("room-deleted.json"));
        // ROOM_UPDATED with the deletion's timestamp, replayed by hand from the DLT after the deletion.
        service.apply(event(ContractExamples.read("room-updated.json")
                .replace("2026-12-09T08:30:00Z", "2026-12-09T16:00:00Z")));

        assertThat(replica().isDeleted()).isTrue();
    }

    @Test
    void ignoresStaleReplayAfterDelete() {
        service.apply(event("room-updated.json"));
        service.apply(event("room-deleted.json"));
        // ROOM_CREATED dead-lettered earlier and replayed by hand after the room was deleted.
        service.apply(event("room-created.json"));

        assertThat(replica().isDeleted()).isTrue();
        assertThat(replica().getCapacity()).isEqualTo(100);
        assertThat(replica().getUpdatedAt()).isEqualTo(Instant.parse("2026-12-09T16:00:00Z"));
        assertThat(processedEventCount()).isEqualTo(3);
    }

    @Test
    void invalidEventLeavesNoTrace() {
        RoomEvent invalid = event("room-created.json");
        RoomEvent withoutRoom = new RoomEvent(invalid.eventId(), invalid.eventType(), invalid.timestamp(), null);

        assertThatThrownBy(() -> service.apply(withoutRoom)).isInstanceOf(InvalidEventException.class);
        assertThat(processedEventCount()).isZero();
        assertThat(rooms.count()).isZero();
    }

    private RoomReplica replica() {
        return rooms.findById(ContractExamples.ROOM_ID).orElseThrow();
    }

    private long processedEventCount() {
        return jdbc.sql("SELECT count(*) FROM processed_event").query(Long.class).single();
    }

    private RoomEvent event(String fileOrJson) {
        String json = fileOrJson.endsWith(".json") ? ContractExamples.read(fileOrJson) : fileOrJson;
        return jsonMapper.readValue(json, RoomEvent.class);
    }
}

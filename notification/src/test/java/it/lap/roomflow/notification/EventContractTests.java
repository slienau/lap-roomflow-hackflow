package it.lap.roomflow.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import it.lap.roomflow.notification.kafka.InvalidEventException;
import it.lap.roomflow.notification.room.RoomEvent;
import it.lap.roomflow.notification.room.RoomEventType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class EventContractTests {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    void deserializesAllRoomContractExamples() throws IOException {
        RoomEvent created = jsonMapper.readValue(readContract("room-created.json"), RoomEvent.class);
        created.validate();
        assertThat(created.eventId()).isEqualTo(UUID.fromString("3f6c1e2a-8b1d-4c39-9a51-0c2f7d1e5a01"));
        assertThat(created.eventType()).isEqualTo(RoomEventType.ROOM_CREATED);
        assertThat(created.room().name()).isEqualTo("A-101 Lecture Hall");
        assertThat(created.room().capacity()).isEqualTo(120);

        RoomEvent updated = jsonMapper.readValue(readContract("room-updated.json"), RoomEvent.class);
        updated.validate();
        assertThat(updated.eventType()).isEqualTo(RoomEventType.ROOM_UPDATED);
        assertThat(updated.room().capacity()).isEqualTo(100);

        RoomEvent deleted = jsonMapper.readValue(readContract("room-deleted.json"), RoomEvent.class);
        deleted.validate();
        assertThat(deleted.eventType()).isEqualTo(RoomEventType.ROOM_DELETED);
    }

    @Test
    void ignoresUnknownFieldsPerEventContract() {
        String json = """
                {
                  "eventId": "3f6c1e2a-8b1d-4c39-9a51-0c2f7d1e5a99",
                  "eventType": "ROOM_CREATED",
                  "timestamp": "2026-12-09T08:00:00Z",
                  "extraEnvelopeField": "ignored",
                  "room": {
                    "id": "00000000-0000-4000-a000-000000000101",
                    "buildingId": "00000000-0000-4000-a000-0000000000b1",
                    "name": "A-101 Lecture Hall",
                    "capacity": 120,
                    "type": "LECTURE",
                    "equipment": ["projector"],
                    "extraRoomField": 42
                  }
                }
                """;
        RoomEvent event = jsonMapper.readValue(json, RoomEvent.class);
        event.validate();
        assertThat(event.room().name()).isEqualTo("A-101 Lecture Hall");
    }

    @Test
    void rejectsInvalidPayloads() {
        var missingRoom = new RoomEvent(UUID.randomUUID(), RoomEventType.ROOM_CREATED, Instant.now(), null);
        assertThatThrownBy(missingRoom::validate).isInstanceOf(InvalidEventException.class);

        var blankName = new RoomEvent(
                UUID.randomUUID(),
                RoomEventType.ROOM_CREATED,
                Instant.now(),
                new RoomEvent.RoomSnapshot(UUID.randomUUID(), UUID.randomUUID(), " ", 10, "MEETING", List.of()));
        assertThatThrownBy(blankName::validate).isInstanceOf(InvalidEventException.class);
    }

    static String readContract(String filename) throws IOException {
        Path fromModule = Path.of("../contracts/events", filename);
        Path path = Files.exists(fromModule) ? fromModule : Path.of("contracts/events", filename);
        return Files.readString(path);
    }
}

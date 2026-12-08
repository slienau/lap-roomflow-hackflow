package it.lap.roomflow.booking.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import it.lap.roomflow.booking.kafka.InvalidEventException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Every catalog.rooms example in contracts/events parses into a valid {@link RoomEvent}. */
class RoomEventContractTests {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @ParameterizedTest
    @ValueSource(strings = {"room-created.json", "room-updated.json", "room-deleted.json"})
    void parsesContractExample(String file) {
        RoomEvent event = parse(ContractExamples.read(file));

        event.requireValid();
        assertThat(event.room().id()).isEqualTo(ContractExamples.ROOM_ID);
        assertThat(event.room().type()).isEqualTo(RoomType.LECTURE);
    }

    @Test
    void readsEveryStoredField() {
        RoomEvent event = parse(ContractExamples.read("room-updated.json"));

        assertThat(event.eventId()).isEqualTo(UUID.fromString("3f6c1e2a-8b1d-4c39-9a51-0c2f7d1e5a02"));
        assertThat(event.eventType()).isEqualTo(RoomEventType.ROOM_UPDATED);
        assertThat(event.timestamp()).isEqualTo(Instant.parse("2026-12-09T08:30:00Z"));
        assertThat(event.room()).isEqualTo(new RoomEvent.Room(ContractExamples.ROOM_ID,
                UUID.fromString("00000000-0000-4000-a000-0000000000b1"), "A-101 Lecture Hall", 100, RoomType.LECTURE));
    }

    @Test
    void rejectsEventWithoutRoom() {
        RoomEvent event = parse("""
                {"eventId":"3f6c1e2a-8b1d-4c39-9a51-0c2f7d1e5a09","eventType":"ROOM_CREATED",
                 "timestamp":"2026-12-09T08:00:00Z"}""");

        assertThatThrownBy(event::requireValid).isInstanceOf(InvalidEventException.class);
    }

    @Test
    void rejectsCapacityBelowOne() {
        RoomEvent event = parse(ContractExamples.read("room-created.json")
                .replace("\"capacity\": 120", "\"capacity\": 0"));

        assertThatThrownBy(event::requireValid).isInstanceOf(InvalidEventException.class);
    }

    @Test
    void rejectsBlankName() {
        RoomEvent event = parse(ContractExamples.read("room-created.json")
                .replace("\"A-101 Lecture Hall\"", "\" \""));

        assertThatThrownBy(event::requireValid).isInstanceOf(InvalidEventException.class);
    }

    @Test
    void rejectsUnknownRoomType() {
        String json = ContractExamples.read("room-created.json").replace("\"LECTURE\"", "\"AUDITORIUM\"");

        assertThatThrownBy(() -> parse(json)).isInstanceOf(JacksonException.class);
    }

    @Test
    void rejectsUnknownEventType() {
        String json = ContractExamples.read("room-created.json").replace("\"ROOM_CREATED\"", "\"ROOM_ARCHIVED\"");

        assertThatThrownBy(() -> parse(json)).isInstanceOf(JacksonException.class);
    }

    private RoomEvent parse(String json) {
        return jsonMapper.readValue(json, RoomEvent.class);
    }
}

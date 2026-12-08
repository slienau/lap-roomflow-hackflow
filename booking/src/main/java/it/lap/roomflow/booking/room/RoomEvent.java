package it.lap.roomflow.booking.room;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import it.lap.roomflow.booking.kafka.InvalidEventException;
import java.time.Instant;
import java.util.UUID;

/**
 * An event on {@code catalog.rooms} with the fields the replica stores (docs/events.md#event-bodies).
 * Unknown fields such as {@code room.equipment} are ignored. An unknown {@code eventType} or {@code room.type}
 * fails JSON parsing, so it is dead-lettered without retry like any other unparseable record.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record RoomEvent(UUID eventId, RoomEventType eventType, Instant timestamp, Room room) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Room(UUID id, UUID buildingId, String name, Integer capacity, RoomType type) {
    }

    /** Throws {@link InvalidEventException} if a field the contract requires is missing or invalid. */
    void requireValid() {
        if (eventId == null || eventType == null || timestamp == null || room == null) {
            throw invalid("missing eventId, eventType, timestamp or room");
        }
        if (room.id() == null || room.buildingId() == null || room.type() == null) {
            throw invalid("missing room.id, room.buildingId or room.type");
        }
        if (room.name() == null || room.name().isBlank()) {
            throw invalid("missing room.name");
        }
        if (room.capacity() == null || room.capacity() < 1) {
            throw invalid("room.capacity must be at least 1");
        }
    }

    private InvalidEventException invalid(String reason) {
        return new InvalidEventException("Room event " + eventId + " breaks the contract: " + reason);
    }
}

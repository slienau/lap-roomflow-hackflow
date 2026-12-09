package it.lap.roomflow.notification.room;

import it.lap.roomflow.notification.kafka.InvalidEventException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record RoomEvent(
        UUID eventId,
        RoomEventType eventType,
        Instant timestamp,
        RoomSnapshot room) {

    public record RoomSnapshot(
            UUID id,
            UUID buildingId,
            String name,
            Integer capacity,
            String type,
            List<String> equipment) {
    }

    public void validate() {
        if (eventId == null || eventType == null || timestamp == null || room == null) {
            throw new InvalidEventException("Room event is missing required envelope or room payload");
        }
        if (room.id() == null || room.buildingId() == null
                || room.name() == null || room.name().isBlank()
                || room.capacity() == null || room.capacity() < 1) {
            throw new InvalidEventException("Room event " + eventId + " has invalid room fields");
        }
    }
}

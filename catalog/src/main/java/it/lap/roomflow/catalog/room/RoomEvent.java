package it.lap.roomflow.catalog.room;

import it.lap.roomflow.catalog.outbox.OutboxMessage;
import java.time.Instant;
import java.util.UUID;

/**
 * A catalog.rooms event: envelope plus a full snapshot of the room after the change, for ROOM_DELETED the last
 * known state (docs/events.md, contracts/events/room-*.json).
 */
record RoomEvent(UUID eventId, String eventType, Instant timestamp, RoomResponse room) implements OutboxMessage {

    static final String TOPIC = "catalog.rooms";

    static RoomEvent of(RoomEventType type, Room room, Instant timestamp) {
        return new RoomEvent(UUID.randomUUID(), type.name(), timestamp, RoomResponse.from(room));
    }
}

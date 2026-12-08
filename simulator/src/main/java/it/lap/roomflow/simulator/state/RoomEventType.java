package it.lap.roomflow.simulator.state;

/** Event types on {@code catalog.rooms} (docs/events.md). An unknown value fails deserialization. */
enum RoomEventType {
    ROOM_CREATED,
    ROOM_UPDATED,
    ROOM_DELETED
}

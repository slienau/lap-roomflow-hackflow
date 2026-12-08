package it.lap.roomflow.booking.room;

/** Event types on {@code catalog.rooms} (docs/events.md#topics). Any other type is dead-lettered. */
enum RoomEventType {
    ROOM_CREATED,
    ROOM_UPDATED,
    ROOM_DELETED
}

package it.lap.roomflow.booking.booking;

import java.util.UUID;

/** The room is not in the replica or is deleted (400 {@code UNKNOWN_ROOM}, docs/api.md). */
public class UnknownRoomException extends RuntimeException {

    private final UUID roomId;

    UnknownRoomException(UUID roomId) {
        super("Room " + roomId + " does not exist or has been deleted");
        this.roomId = roomId;
    }

    public UUID getRoomId() {
        return roomId;
    }
}

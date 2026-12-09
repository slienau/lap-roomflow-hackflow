package it.lap.roomflow.booking.booking;

import it.lap.roomflow.booking.room.RoomReplica;

/** More expected attendees than the room's capacity (409 {@code CAPACITY_EXCEEDED}, docs/services/booking.md#api). */
public class CapacityExceededException extends RuntimeException {

    CapacityExceededException(RoomReplica room, int expectedAttendees) {
        // expectedAttendees > capacity ≥ 1, so "attendees" is always plural.
        super("Room " + room.getName() + " has a capacity of " + room.getCapacity() + ", but " + expectedAttendees
                + " attendees are expected");
    }
}

package it.lap.roomflow.booking.booking;

import it.lap.roomflow.booking.room.RoomReplica;

/**
 * Another active booking of the same room overlaps the requested interval (409 {@code BOOKING_OVERLAP},
 * docs/services/booking.md#api). Names the first conflicting booking, so the client can look it up.
 */
public class BookingOverlapException extends RuntimeException {

    BookingOverlapException(RoomReplica room, Booking conflicting) {
        super("Room " + room.getName() + " is already booked from " + conflicting.getStartAt() + " to "
                + conflicting.getEndAt() + " (booking " + conflicting.getId() + ")");
    }
}

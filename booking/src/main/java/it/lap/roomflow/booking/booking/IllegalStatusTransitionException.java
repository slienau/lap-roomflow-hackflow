package it.lap.roomflow.booking.booking;

import java.util.UUID;

/** Only {@code CONFIRMED} bookings can be changed or cancelled (409 {@code ILLEGAL_STATUS_TRANSITION}). */
public class IllegalStatusTransitionException extends RuntimeException {

    IllegalStatusTransitionException(UUID id, BookingStatus status) {
        super("Booking " + id + " is " + status + "; only CONFIRMED bookings can be changed or cancelled");
    }
}

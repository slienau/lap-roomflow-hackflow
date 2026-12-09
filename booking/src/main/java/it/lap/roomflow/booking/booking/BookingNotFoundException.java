package it.lap.roomflow.booking.booking;

import java.util.UUID;

/** No booking with this id (404). */
public class BookingNotFoundException extends RuntimeException {

    BookingNotFoundException(UUID id) {
        super("Booking " + id + " does not exist");
    }
}

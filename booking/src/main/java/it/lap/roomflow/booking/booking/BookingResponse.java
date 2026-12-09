package it.lap.roomflow.booking.booking;

import java.time.Instant;
import java.util.UUID;

/** A booking as the API returns it: the same fields as {@code booking} in the booking events (contracts/events). */
public record BookingResponse(
        UUID id,
        UUID roomId,
        String organizer,
        String title,
        Instant start,
        Instant end,
        int expectedAttendees,
        BookingStatus status,
        Instant createdAt) {

    static BookingResponse from(Booking booking) {
        return new BookingResponse(booking.getId(), booking.getRoomId(), booking.getOrganizer(), booking.getTitle(),
                booking.getStartAt(), booking.getEndAt(), booking.getExpectedAttendees(), booking.getStatus(),
                booking.getCreatedAt());
    }
}

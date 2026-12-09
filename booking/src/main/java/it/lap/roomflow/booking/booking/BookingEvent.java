package it.lap.roomflow.booking.booking;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.UUID;

/**
 * An event on {@code bookings.events}: the envelope and a full snapshot of the booking after the change
 * (docs/events.md#bookingsevents-booking_, examples in contracts/events/booking-*.json).
 *
 * <p>{@code reason} is only part of {@code BOOKING_CANCELLED}; for every other type it is null and left out of the
 * JSON, as in the examples.
 */
public record BookingEvent(
        UUID eventId,
        BookingEventType eventType,
        Instant timestamp,
        Snapshot booking,
        @JsonInclude(JsonInclude.Include.NON_NULL) CancellationReason reason) {

    /**
     * The {@code booking} body. Its own record rather than {@code BookingResponse}, so a change of the API response
     * cannot change the event contract by accident.
     */
    public record Snapshot(
            UUID id,
            UUID roomId,
            String organizer,
            String title,
            Instant start,
            Instant end,
            int expectedAttendees,
            BookingStatus status,
            Instant createdAt) {

        static Snapshot of(Booking booking) {
            return new Snapshot(booking.getId(), booking.getRoomId(), booking.getOrganizer(), booking.getTitle(),
                    booking.getStartAt(), booking.getEndAt(), booking.getExpectedAttendees(), booking.getStatus(),
                    booking.getCreatedAt());
        }
    }
}

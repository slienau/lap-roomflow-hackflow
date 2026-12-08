package it.lap.roomflow.analytics.booking;

import it.lap.roomflow.analytics.kafka.InvalidEventException;
import java.time.Instant;
import java.util.UUID;

public record BookingEvent(
        UUID eventId,
        BookingEventType eventType,
        Instant timestamp,
        BookingSnapshot booking,
        String reason) {

    public record BookingSnapshot(
            UUID id,
            UUID roomId,
            String organizer,
            String title,
            Instant start,
            Instant end,
            Integer expectedAttendees,
            BookingStatus status,
            Instant createdAt) {
    }

    public void validate() {
        if (eventId == null || eventType == null || timestamp == null || booking == null) {
            throw new InvalidEventException("Booking event is missing required envelope or booking payload");
        }
        if (booking.id() == null || booking.roomId() == null
                || booking.start() == null || booking.end() == null
                || !booking.start().isBefore(booking.end())
                || booking.status() == null || booking.createdAt() == null) {
            throw new InvalidEventException("Booking event " + eventId + " has invalid booking fields");
        }
    }
}

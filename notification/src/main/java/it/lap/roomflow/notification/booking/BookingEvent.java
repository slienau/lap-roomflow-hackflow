package it.lap.roomflow.notification.booking;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import it.lap.roomflow.notification.kafka.InvalidEventException;
import java.time.Instant;
import java.util.UUID;

/**
 * Event payload consumed from {@code bookings.events} (docs/events.md#bookingsevents-booking_).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BookingEvent(
        UUID eventId,
        BookingEventType eventType,
        Instant timestamp,
        BookingPayload booking,
        CancellationReason reason) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BookingPayload(
            UUID id,
            UUID roomId,
            String organizer,
            String title,
            Instant start,
            Instant end,
            Integer expectedAttendees,
            String status,
            Instant createdAt) {
    }

    public void validate() {
        if (eventId == null || eventType == null || timestamp == null || booking == null) {
            throw new InvalidEventException("Booking event is missing required envelope or booking payload");
        }
        if (booking.id() == null || booking.roomId() == null
                || isBlank(booking.organizer()) || isBlank(booking.title())
                || booking.start() == null || booking.end() == null
                || !booking.start().isBefore(booking.end())) {
            throw new InvalidEventException("Booking event " + eventId + " has invalid booking fields");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}

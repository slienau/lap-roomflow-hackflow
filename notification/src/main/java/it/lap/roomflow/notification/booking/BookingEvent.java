package it.lap.roomflow.notification.booking;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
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
}

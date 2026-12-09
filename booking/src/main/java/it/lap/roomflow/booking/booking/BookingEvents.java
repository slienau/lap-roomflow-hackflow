package it.lap.roomflow.booking.booking;

import it.lap.roomflow.booking.outbox.Outbox;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes booking events through the outbox (ADR 0004, docs/services/booking.md#events). Every writer of a booking
 * status (API, check-in, no-show sweep, room deletion) calls {@link #publish} in its transaction, after the statement
 * that changed the booking and so locked its row: two events of one booking then get outbox ids in commit order.
 */
@Component
public class BookingEvents {

    /** docs/events.md#topics */
    static final String TOPIC = "bookings.events";

    private final Outbox outbox;
    private final JsonMapper jsonMapper;

    BookingEvents(Outbox outbox, JsonMapper jsonMapper) {
        this.outbox = outbox;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Writes one event about {@code booking}, read after the change. Its {@code timestamp} is the booking's
     * {@code updatedAt}, which never moves backwards, so consumers that drop older snapshots keep the latest one.
     * {@code reason} is required for {@code BOOKING_CANCELLED} and must be null otherwise.
     */
    public void publish(BookingEventType type, Booking booking, CancellationReason reason) {
        if ((type == BookingEventType.BOOKING_CANCELLED) != (reason != null)) {
            throw new IllegalArgumentException("A reason belongs to BOOKING_CANCELLED and only there, got " + type
                    + " with reason " + reason);
        }
        BookingEvent event = new BookingEvent(UUID.randomUUID(), type, booking.getUpdatedAt(),
                BookingEvent.Snapshot.of(booking), reason);
        // Key = roomId: all events of a room land in one partition, in order (docs/events.md#producer-rules).
        outbox.add(event.eventId(), type.name(), TOPIC, booking.getRoomId().toString(),
                jsonMapper.writeValueAsString(event));
    }
}

package it.lap.roomflow.booking.booking;

import it.lap.roomflow.booking.room.RoomDeleted;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Hands a room deletion from the {@code catalog.rooms} consumer to {@link BookingService}. A plain, synchronous
 * {@link EventListener}, not a {@code @TransactionalEventListener}: it runs inside the consumer's transaction, so the
 * replica change, the dedup mark, the cancellations and their outbox rows commit together, and an exception
 * propagates to the consumer, which retries and finally dead-letters the record.
 */
@Component
class RoomDeletionListener {

    private final BookingService bookings;

    RoomDeletionListener(BookingService bookings) {
        this.bookings = bookings;
    }

    @EventListener
    void onRoomDeleted(RoomDeleted roomDeleted) {
        bookings.cancelForDeletedRoom(roomDeleted.roomId(), roomDeleted.deletedAt());
    }
}

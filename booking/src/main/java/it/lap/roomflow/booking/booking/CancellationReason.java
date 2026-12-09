package it.lap.roomflow.booking.booking;

/**
 * Why a booking was cancelled: the top-level {@code reason} of {@code BOOKING_CANCELLED} (docs/events.md).
 * {@code ROOM_DELETED} is added with the room-deletion reaction (#20).
 */
public enum CancellationReason {
    /** {@code DELETE /bookings/{id}} or {@code PUT} with {@code status = CANCELLED}. */
    USER
}

package it.lap.roomflow.booking.booking;

/** Why a booking was cancelled: the top-level {@code reason} of {@code BOOKING_CANCELLED} (docs/events.md). */
public enum CancellationReason {
    /** {@code DELETE /bookings/{id}} or {@code PUT} with {@code status = CANCELLED}. */
    USER,
    /** The room was deleted in Catalog ({@code ROOM_DELETED} on {@code catalog.rooms}). */
    ROOM_DELETED
}

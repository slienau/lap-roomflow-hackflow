package it.lap.roomflow.simulator.state;

/** Event types on {@code bookings.events} (docs/events.md). An unknown value fails deserialization. */
enum BookingEventType {
    BOOKING_CREATED,
    BOOKING_UPDATED,
    BOOKING_CANCELLED,
    BOOKING_CHECKED_IN,
    BOOKING_NO_SHOW
}

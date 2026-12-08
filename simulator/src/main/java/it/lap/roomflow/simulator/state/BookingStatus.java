package it.lap.roomflow.simulator.state;

/** Booking statuses as published on {@code bookings.events} (docs/events.md). */
public enum BookingStatus {
    CONFIRMED,
    CANCELLED,
    CHECKED_IN,
    NO_SHOW
}

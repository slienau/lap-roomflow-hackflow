package it.lap.roomflow.booking.booking;

/**
 * The booking events this service publishes on {@code bookings.events} (docs/events.md#bookingsevents-booking_).
 */
public enum BookingEventType {
    BOOKING_CREATED,
    BOOKING_UPDATED,
    BOOKING_CANCELLED,
    BOOKING_CHECKED_IN,
    BOOKING_NO_SHOW
}

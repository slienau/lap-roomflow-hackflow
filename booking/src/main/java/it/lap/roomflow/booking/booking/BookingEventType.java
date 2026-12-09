package it.lap.roomflow.booking.booking;

/**
 * The booking events this service publishes on {@code bookings.events} (docs/events.md#bookingsevents-booking_).
 * {@code BOOKING_CHECKED_IN} and {@code BOOKING_NO_SHOW} are added with check-in (#21) and the no-show sweep (#22).
 */
public enum BookingEventType {
    BOOKING_CREATED,
    BOOKING_UPDATED,
    BOOKING_CANCELLED
}

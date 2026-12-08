package it.lap.roomflow.booking.booking;

/** A booking's status (GLOSSARY.md). Every booking starts {@code CONFIRMED} and changes status at most once. */
public enum BookingStatus {
    CONFIRMED,
    CHECKED_IN,
    CANCELLED,
    NO_SHOW
}

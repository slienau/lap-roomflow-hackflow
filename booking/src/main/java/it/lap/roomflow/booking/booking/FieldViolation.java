package it.lap.roomflow.booking.booking;

/** One invalid request field, rendered as an entry of the Problem Details {@code errors} list (docs/api.md). */
public record FieldViolation(String field, String message) {
}

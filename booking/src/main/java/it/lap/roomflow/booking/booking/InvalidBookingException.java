package it.lap.roomflow.booking.booking;

import java.util.List;

/** A request that breaks a validation rule Bean Validation cannot check alone (400 with field errors). */
public class InvalidBookingException extends RuntimeException {

    private final List<FieldViolation> violations;

    InvalidBookingException(List<FieldViolation> violations) {
        super("Request validation failed");
        this.violations = List.copyOf(violations);
    }

    public List<FieldViolation> getViolations() {
        return violations;
    }
}

package it.lap.roomflow.booking.booking;

import java.util.List;
import java.util.UUID;

/**
 * A request with invalid fields (400). Lists every invalid field at once (docs/api.md#error-body); if one of them is a
 * room that is unknown or deleted in the replica, the problem also carries {@code code: UNKNOWN_ROOM}.
 */
public class InvalidBookingException extends RuntimeException {

    private final List<FieldViolation> violations;
    private final UUID unknownRoomId;

    InvalidBookingException(List<FieldViolation> violations, UUID unknownRoomId) {
        super(unknownRoomId != null && violations.size() == 1
                ? "Room " + unknownRoomId + " does not exist or has been deleted"
                : "Request validation failed");
        this.violations = List.copyOf(violations);
        this.unknownRoomId = unknownRoomId;
    }

    public List<FieldViolation> getViolations() {
        return violations;
    }

    /** Whether the room is unknown or deleted in the replica ({@code UNKNOWN_ROOM}). */
    public boolean isUnknownRoom() {
        return unknownRoomId != null;
    }
}

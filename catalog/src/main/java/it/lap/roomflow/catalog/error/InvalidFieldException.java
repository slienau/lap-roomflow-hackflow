package it.lap.roomflow.catalog.error;

/**
 * A field passed Bean Validation but refers to something that does not exist, e.g. an unknown
 * {@code buildingId} in a room body: 400 with the field in {@code errors} (docs/api.md#status-codes).
 */
public class InvalidFieldException extends RuntimeException {

    private final String field;

    public InvalidFieldException(String field, String message) {
        super(message);
        this.field = field;
    }

    public String getField() {
        return field;
    }
}

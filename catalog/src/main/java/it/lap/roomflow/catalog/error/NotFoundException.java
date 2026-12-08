package it.lap.roomflow.catalog.error;

/** The resource in the path does not exist: 404 (docs/api.md#status-codes). */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }
}

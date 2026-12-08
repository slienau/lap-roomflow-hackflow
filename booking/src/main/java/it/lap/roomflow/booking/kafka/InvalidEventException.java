package it.lap.roomflow.booking.kafka;

/**
 * An event that is valid JSON but breaks the contract in docs/events.md, e.g. a missing required field.
 * Retrying cannot fix it, so the error handler sends it straight to the dead-letter topic.
 */
public class InvalidEventException extends RuntimeException {

    public InvalidEventException(String message) {
        super(message);
    }
}

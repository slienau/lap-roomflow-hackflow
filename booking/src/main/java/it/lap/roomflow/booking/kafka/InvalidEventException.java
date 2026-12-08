package it.lap.roomflow.booking.kafka;

/**
 * An event that is valid JSON but breaks the contract in docs/events.md, e.g. a missing required field.
 * Retried like any other failure and then dead-lettered: events.md rule 4 exempts only unparseable JSON.
 */
public class InvalidEventException extends RuntimeException {

    public InvalidEventException(String message) {
        super(message);
    }
}

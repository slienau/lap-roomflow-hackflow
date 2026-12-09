package it.lap.roomflow.notification.kafka;

/**
 * Thrown when an event violates the contract after JSON parsing (missing required field or invalid value).
 * Retried like any other listener failure and dead-lettered after 3 attempts.
 */
public class InvalidEventException extends RuntimeException {

    public InvalidEventException(String message) {
        super(message);
    }
}

package it.lap.roomflow.simulator.state;

/**
 * An event that parsed as JSON but lacks fields the contract requires. Retrying cannot fix it,
 * so it is registered as not retryable and goes straight to the dead-letter topic.
 */
public class InvalidEventException extends RuntimeException {

    public InvalidEventException(String message) {
        super(message);
    }
}

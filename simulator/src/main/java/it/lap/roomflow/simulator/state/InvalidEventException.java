package it.lap.roomflow.simulator.state;

/**
 * An event that parsed as JSON but breaks the contract (a required field is missing or out of
 * range), or a record without a value. It is retried like any other failure and dead-lettered
 * after the 3rd attempt; only a record that Jackson cannot parse or bind skips the retries
 * (docs/events.md#consumer-rules, rule 4).
 */
public class InvalidEventException extends RuntimeException {

    public InvalidEventException(String message) {
        super(message);
    }
}

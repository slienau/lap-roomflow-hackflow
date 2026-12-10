package it.lap.roomflow.simulator.state;

/**
 * An event that parsed as JSON but breaks the contract: a required field is missing or out of
 * range. It is retried like any other failure and dead-lettered after the 3rd attempt; only JSON
 * that cannot be parsed skips the retries (docs/events.md#consumer-rules, rule 4).
 */
public class InvalidEventException extends RuntimeException {

    public InvalidEventException(String message) {
        super(message);
    }
}

package it.lap.roomflow.booking.kafka;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deduplication of consumed events (docs/events.md#consumer-rules, rule 1).
 *
 * <p>Must run inside the transaction that applies the event: if applying fails, the mark is rolled back
 * with it and the retry starts clean; if it commits, a redelivery of the same event is skipped.
 */
@Component
public class ProcessedEvents {

    private final ProcessedEventRepository repository;
    private final Clock clock;

    ProcessedEvents(ProcessedEventRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** Marks the event as processed; returns {@code false} if it already was, i.e. it must be skipped. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markProcessed(UUID eventId) {
        return repository.insertIfAbsent(eventId, Instant.now(clock)) == 1;
    }
}

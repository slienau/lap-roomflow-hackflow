package it.lap.roomflow.booking.outbox;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The write side of the transactional outbox (ADR 0004, docs/events.md#producer-rules): a record to publish is stored
 * next to the change it describes and is sent by {@link OutboxRelay} after the commit. Knows nothing about what the
 * records mean.
 *
 * <p>Must run inside the transaction of the change: if the change rolls back, so does the record, and if it commits,
 * the record is published even if the broker is down at that moment.
 */
@Component
public class Outbox {

    private final OutboxRepository repository;
    private final Clock clock;

    Outbox(OutboxRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /**
     * Stores a record for {@code topic}; {@code eventType} is the name of its event type, e.g.
     * {@code BOOKING_CREATED}. Rows get their id, and so their publishing order, when inserted. Callers insert after
     * the statement that locks the changed entity, so two records about one entity get ids in commit order
     * (docs/services/booking.md#events).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(UUID eventId, String eventType, String topic, String eventKey, String payload) {
        repository.insert(eventId, eventType, topic, eventKey, payload, Instant.now(clock));
    }
}

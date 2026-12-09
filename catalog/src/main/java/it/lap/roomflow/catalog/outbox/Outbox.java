package it.lap.roomflow.catalog.outbox;

import java.time.Clock;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes an event into the outbox inside the caller's transaction, so the state change and its event commit
 * together or not at all (docs/adr/0004-transactional-outbox.md). Never sends to Kafka itself: that is
 * {@link OutboxRelay}'s job, after the commit.
 */
@Component
public class Outbox {

    private final OutboxRepository events;
    private final JsonMapper json;
    private final Clock clock;

    public Outbox(OutboxRepository events, JsonMapper json, Clock clock) {
        this.events = events;
        this.json = json;
        this.clock = clock;
    }

    /** {@code key} is the Kafka key, always the {@code roomId} (docs/events.md#producer-rules, rule 2). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(String topic, String key, OutboxMessage message) {
        events.save(new OutboxEvent(message.eventId(), message.eventType(), topic, key,
                json.writeValueAsString(message), clock.instant()));
    }
}

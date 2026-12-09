package it.lap.roomflow.catalog.outbox;

import java.time.Clock;
import java.util.concurrent.ExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

/**
 * Publishes unsent outbox rows to Kafka, one at a time in insertion order, and marks each row sent only after the
 * broker acknowledged it (docs/events.md#producer-rules, rule 1). If the broker is down, the row stays unsent and
 * the next run tries again, so no event is lost. A crash between send and mark publishes a row twice; consumers
 * deduplicate on {@code eventId}. Runs in one thread of the one catalog instance, so no locking is needed.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository events;
    private final KafkaTemplate<String, String> kafka;
    private final Clock clock;

    public OutboxRelay(OutboxRepository events, KafkaTemplate<String, String> kafka, Clock clock) {
        this.events = events;
        this.kafka = kafka;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${catalog.outbox.poll-interval}",
            initialDelayString = "${catalog.outbox.poll-interval}")
    public void publishPending() {
        try {
            for (OutboxEvent event : events.findTop100BySentAtIsNullOrderByIdAsc()) {
                if (!publish(event)) {
                    // Stop at the first failure: publishing later rows first would break the per-room order.
                    return;
                }
                events.markSent(event.getId(), clock.instant());
            }
        } catch (DataAccessException | TransactionException e) {
            // Database unreachable: nothing is lost, the rows wait. A row sent but not marked is sent again later.
            log.warn("Outbox not readable, retrying on the next run: {}", e.getMessage());
        }
    }

    private boolean publish(OutboxEvent event) {
        try {
            kafka.send(event.getTopic(), event.getEventKey(), event.getPayload()).get();
            log.info("Published {} eventId={} key={}", event.getEventType(), event.getEventId(), event.getEventKey());
            return true;
        } catch (ExecutionException | RuntimeException e) {
            log.warn("Could not publish eventId={}, retrying on the next run: {}", event.getEventId(), e.getMessage());
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}

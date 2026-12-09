package it.lap.roomflow.booking.outbox;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.data.domain.Limit;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Publishes the outbox to Kafka (ADR 0004, docs/events.md#producer-rules, docs/services/booking.md#events).
 *
 * <p>Unsent rows go out one at a time in id order, and a row is marked sent only after the broker acknowledged it,
 * so the records of one key keep their order. The first failure ends the run; the next run starts again at that row,
 * so no row is ever skipped and a broker outage only delays events. A crash between the acknowledgement and the mark
 * sends the row again, which idempotent consumers absorb. Relies on one instance of the service.
 *
 * <p>No database transaction is held while waiting for the broker; each mark is its own short transaction.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    /** Rows read per query; a run keeps reading until no unsent row is left. */
    private static final Limit BATCH = Limit.of(100);

    private final OutboxRepository repository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final Clock clock;

    OutboxRelay(OutboxRepository repository, KafkaTemplate<String, String> kafkaTemplate, Clock clock) {
        this.repository = repository;
        this.kafkaTemplate = kafkaTemplate;
        this.clock = clock;
    }

    /**
     * Publishes every unsent row, oldest first, until none is left or one fails. The initial delay equals the poll
     * interval, so a test that sets a long interval and calls this method itself never races a scheduled run.
     *
     * <p>Runs on Boot's scheduler, which has one thread by default: while the broker is down, a run blocks it until
     * Kafka's delivery timeout completes the send.
     */
    @Scheduled(initialDelayString = "${roomflow.outbox.poll-interval}",
            fixedDelayString = "${roomflow.outbox.poll-interval}")
    public void publishPending() {
        List<OutboxMessage> batch = repository.findBySentAtIsNullOrderByIdAsc(BATCH);
        while (!batch.isEmpty()) {
            for (OutboxMessage message : batch) {
                if (!publish(message)) {
                    return;
                }
            }
            batch = repository.findBySentAtIsNullOrderByIdAsc(BATCH);
        }
    }

    /** Sends one row and waits for the acknowledgement; returns {@code false} if it was not acknowledged. */
    private boolean publish(OutboxMessage message) {
        try {
            // No own timeout: Kafka's delivery timeout completes the future, with the broker's answer or an error.
            kafkaTemplate.send(message.getTopic(), message.getEventKey(), message.getPayload()).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while publishing eventId={}; it stays unsent", message.getEventId());
            return false;
        } catch (ExecutionException | RuntimeException e) {
            // Never the payload: it contains the organizer's e-mail address (docs/guidelines.md: logging).
            log.warn("Publishing {} eventId={} to {} failed, retrying on the next poll: {}", message.getEventType(),
                    message.getEventId(), message.getTopic(),
                    NestedExceptionUtils.getMostSpecificCause(e).getMessage());
            return false;
        }
        repository.markSent(message.getId(), Instant.now(clock));
        log.debug("Published {} eventId={} to {} key={}", message.getEventType(), message.getEventId(),
                message.getTopic(), message.getEventKey());
        return true;
    }
}

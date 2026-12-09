package it.lap.roomflow.catalog.outbox;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.CannotCreateTransactionException;

/** The relay keeps an event until the broker acknowledged it, and never publishes a later one before it. */
class OutboxRelayTest {

    private static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");

    private final OutboxRepository events = mock();
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock();
    private final OutboxRelay relay = new OutboxRelay(events, kafka, Clock.fixed(NOW, ZoneOffset.UTC));

    private final OutboxEvent first = event("first");
    private final OutboxEvent second = event("second");

    @Test
    void keepsEventsUnsentWhileTheBrokerIsDown() {
        given(events.findTop100BySentAtIsNullOrderByIdAsc()).willReturn(List.of(first, second));
        given(kafka.send("catalog.rooms", "room-1", "first"))
                .willReturn(CompletableFuture.failedFuture(new TimeoutException("broker down")));

        relay.publishPending();

        verify(events, never()).markSent(any(), any());
        verify(kafka, never()).send("catalog.rooms", "room-1", "second");
    }

    @Test
    void publishesInOrderAndMarksEachSentOnceTheBrokerIsBack() {
        given(events.findTop100BySentAtIsNullOrderByIdAsc()).willReturn(List.of(first, second));
        given(kafka.send(any(), any(), any()))
                .willReturn(CompletableFuture.completedFuture(new SendResult<>(null, null)));

        relay.publishPending();

        InOrder order = inOrder(kafka, events);
        order.verify(kafka).send("catalog.rooms", "room-1", "first");
        order.verify(events).markSent(first.getId(), NOW);
        order.verify(kafka).send("catalog.rooms", "room-1", "second");
        order.verify(events).markSent(second.getId(), NOW);
    }

    @Test
    void waitsQuietlyWhileTheDatabaseIsDown() {
        given(events.findTop100BySentAtIsNullOrderByIdAsc())
                .willThrow(new CannotCreateTransactionException("database down"));

        relay.publishPending();

        verify(kafka, never()).send(any(), any(), any());
    }

    private static OutboxEvent event(String payload) {
        return new OutboxEvent(UUID.randomUUID(), "ROOM_UPDATED", "catalog.rooms", "room-1", payload, NOW);
    }
}

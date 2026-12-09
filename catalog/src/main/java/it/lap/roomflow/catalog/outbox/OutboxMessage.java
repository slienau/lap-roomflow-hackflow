package it.lap.roomflow.catalog.outbox;

import java.time.Instant;
import java.util.UUID;

/** An event in the common envelope (docs/events.md#envelope); the record is written to Kafka as JSON. */
public interface OutboxMessage {

    UUID eventId();

    String eventType();

    Instant timestamp();
}

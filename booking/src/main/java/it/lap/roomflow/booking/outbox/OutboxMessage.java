package it.lap.roomflow.booking.outbox;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * One row of the outbox: a Kafka record waiting to be published, or already published once {@code sentAt} is set.
 * Inserted only through {@link Outbox}, read and marked sent only by {@link OutboxRelay}.
 */
@Entity
@Table(name = "outbox")
class OutboxMessage {

    /** Assigned by the database on insert; the relay publishes in this order. */
    @Id
    private Long id;

    private UUID eventId;

    private String eventType;

    private String topic;

    private String eventKey;

    private String payload;

    private Instant createdAt;

    private Instant sentAt;

    protected OutboxMessage() {
    }

    Long getId() {
        return id;
    }

    UUID getEventId() {
        return eventId;
    }

    String getEventType() {
        return eventType;
    }

    String getTopic() {
        return topic;
    }

    String getEventKey() {
        return eventKey;
    }

    String getPayload() {
        return payload;
    }
}

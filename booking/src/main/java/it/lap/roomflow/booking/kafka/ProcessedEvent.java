package it.lap.roomflow.booking.kafka;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** An event this service has already applied. Written only through {@link ProcessedEvents}. */
@Entity
@Table(name = "processed_event")
class ProcessedEvent {

    @Id
    private UUID eventId;

    private Instant processedAt;

    protected ProcessedEvent() {
    }
}

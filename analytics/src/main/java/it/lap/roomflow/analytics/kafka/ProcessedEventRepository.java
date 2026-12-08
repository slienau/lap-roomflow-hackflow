package it.lap.roomflow.analytics.kafka;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records processed event IDs inside the caller's transaction so duplicate deliveries are skipped safely.
 */
@Repository
public class ProcessedEventRepository {

    private final JdbcClient jdbc;
    private final Clock clock;

    public ProcessedEventRepository(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Attempts to claim {@code eventId}. Must run inside an active transaction.
     *
     * @return {@code true} if this event has not been processed yet; {@code false} if already recorded.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markProcessed(UUID eventId) {
        int inserted = jdbc.sql("""
                INSERT INTO processed_event (event_id, processed_at)
                VALUES (:eventId, :processedAt)
                ON CONFLICT (event_id) DO NOTHING
                """)
                .param("eventId", eventId)
                .param("processedAt", OffsetDateTime.ofInstant(Instant.now(clock), ZoneOffset.UTC))
                .update();
        return inserted == 1;
    }
}

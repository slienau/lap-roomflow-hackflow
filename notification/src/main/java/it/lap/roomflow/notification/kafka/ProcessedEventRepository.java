package it.lap.roomflow.notification.kafka;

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

    public ProcessedEventRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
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
                VALUES (:eventId, NOW())
                ON CONFLICT (event_id) DO NOTHING
                """)
                .param("eventId", eventId)
                .update();
        return inserted == 1;
    }
}

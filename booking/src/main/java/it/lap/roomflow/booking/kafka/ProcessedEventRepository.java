package it.lap.roomflow.booking.kafka;

import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ProcessedEventRepository extends JpaRepository<ProcessedEvent, UUID> {

    /**
     * Inserts the eventId unless it is already there and returns the number of inserted rows (0 or 1).
     * ON CONFLICT instead of catching the key violation: in PostgreSQL a failed statement aborts the
     * whole transaction, so the caller could not continue or commit anything else in it.
     */
    @Modifying
    @Query(value = """
            INSERT INTO processed_event (event_id, processed_at)
            VALUES (:eventId, :processedAt)
            ON CONFLICT (event_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("eventId") UUID eventId, @Param("processedAt") Instant processedAt);
}

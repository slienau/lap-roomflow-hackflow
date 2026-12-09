package it.lap.roomflow.booking.outbox;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

interface OutboxRepository extends JpaRepository<OutboxMessage, Long> {

    /**
     * Inserts a row with the next id. A statement rather than {@code save}: an identity id is inserted at once on
     * persist, while the caller's pending changes would be flushed only at commit. Flushing first keeps the outbox
     * insert after the caller's own statements, e.g. after the booking insert of the same transaction.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO outbox (event_id, event_type, topic, event_key, payload, created_at)
            VALUES (:eventId, :eventType, :topic, :eventKey, :payload, :createdAt)
            """, nativeQuery = true)
    void insert(@Param("eventId") UUID eventId, @Param("eventType") String eventType, @Param("topic") String topic,
            @Param("eventKey") String eventKey, @Param("payload") String payload,
            @Param("createdAt") Instant createdAt);

    /** The oldest unsent rows, in the order they were inserted. Served by {@code outbox_unsent_idx}. */
    List<OutboxMessage> findBySentAtIsNullOrderByIdAsc(Limit limit);

    /** Its own short transaction: the relay holds none while it waits for the broker. */
    @Transactional
    @Modifying
    @Query("UPDATE OutboxMessage m SET m.sentAt = :sentAt WHERE m.id = :id")
    void markSent(@Param("id") Long id, @Param("sentAt") Instant sentAt);
}

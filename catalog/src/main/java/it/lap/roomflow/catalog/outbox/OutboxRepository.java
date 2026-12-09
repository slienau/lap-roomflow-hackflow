package it.lap.roomflow.catalog.outbox;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface OutboxRepository extends JpaRepository<OutboxEvent, Long> {

    /** The next unsent events in insertion order (docs/events.md#producer-rules, rule 1). */
    List<OutboxEvent> findTop100BySentAtIsNullOrderByIdAsc();

    @Transactional
    @Modifying
    @Query("UPDATE OutboxEvent e SET e.sentAt = :sentAt WHERE e.id = :id")
    void markSent(Long id, Instant sentAt);
}

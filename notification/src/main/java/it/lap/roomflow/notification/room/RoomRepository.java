package it.lap.roomflow.notification.room;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class RoomRepository {

    private final JdbcClient jdbc;

    public RoomRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void upsert(UUID id, String name, Instant updatedAt) {
        save(id, name, false, updatedAt);
    }

    public void markDeleted(UUID id, String name, Instant updatedAt) {
        save(id, name, true, updatedAt);
    }

    /**
     * Looks up a room's name regardless of whether it was deleted, so room-deleted emails still display the name.
     */
    public Optional<String> findNameById(UUID roomId) {
        return jdbc.sql("SELECT name FROM room WHERE id = :id")
                .param("id", roomId)
                .query(String.class)
                .optional();
    }

    private void save(UUID id, String name, boolean deleted, Instant updatedAt) {
        jdbc.sql("""
                INSERT INTO room (id, name, deleted, updated_at)
                VALUES (:id, :name, :deleted, :updatedAt)
                ON CONFLICT (id) DO UPDATE SET
                    name = EXCLUDED.name,
                    deleted = EXCLUDED.deleted,
                    updated_at = EXCLUDED.updated_at
                WHERE room.updated_at <= EXCLUDED.updated_at
                """)
                .param("id", id)
                .param("name", name)
                .param("deleted", deleted)
                .param("updatedAt", OffsetDateTime.ofInstant(updatedAt, ZoneOffset.UTC))
                .update();
    }
}

package it.lap.roomflow.analytics.room;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class RoomRepository {

    private final JdbcClient jdbc;

    RoomRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void upsert(UUID id, UUID buildingId, String name, int capacity, boolean deleted, Instant updatedAt) {
        jdbc.sql("""
                INSERT INTO room (id, building_id, name, capacity, deleted, updated_at)
                VALUES (:id, :buildingId, :name, :capacity, :deleted, :updatedAt)
                ON CONFLICT (id) DO UPDATE SET
                    building_id = EXCLUDED.building_id,
                    name = EXCLUDED.name,
                    capacity = EXCLUDED.capacity,
                    deleted = EXCLUDED.deleted,
                    updated_at = EXCLUDED.updated_at
                WHERE room.updated_at <= EXCLUDED.updated_at
                """)
                .param("id", id)
                .param("buildingId", buildingId)
                .param("name", name)
                .param("capacity", capacity)
                .param("deleted", deleted)
                .param("updatedAt", OffsetDateTime.ofInstant(updatedAt, ZoneOffset.UTC))
                .update();
    }
}

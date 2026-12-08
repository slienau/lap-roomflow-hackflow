package it.lap.roomflow.analytics.occupancy;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class OccupancyRepository {

    private final JdbcClient jdbc;

    OccupancyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void upsertCurrentOccupancy(UUID roomId, int peopleCount, Instant measuredAt) {
        jdbc.sql("""
                INSERT INTO room_current_occupancy (room_id, people_count, measured_at)
                VALUES (:roomId, :peopleCount, :measuredAt)
                ON CONFLICT (room_id) DO UPDATE SET
                    people_count = EXCLUDED.people_count,
                    measured_at = EXCLUDED.measured_at
                WHERE room_current_occupancy.measured_at <= EXCLUDED.measured_at
                """)
                .param("roomId", roomId)
                .param("peopleCount", peopleCount)
                .param("measuredAt", OffsetDateTime.ofInstant(measuredAt, ZoneOffset.UTC))
                .update();
    }

    void insertOccupiedReading(UUID eventId, UUID roomId, Instant measuredAt, int occupiedSeconds) {
        jdbc.sql("""
                INSERT INTO occupancy_reading (event_id, room_id, measured_at, occupied_seconds)
                VALUES (:eventId, :roomId, :measuredAt, :occupiedSeconds)
                ON CONFLICT (event_id) DO NOTHING
                """)
                .param("eventId", eventId)
                .param("roomId", roomId)
                .param("measuredAt", OffsetDateTime.ofInstant(measuredAt, ZoneOffset.UTC))
                .param("occupiedSeconds", occupiedSeconds)
                .update();
    }

    List<RoomOccupancyRow> findLiveOccupancy(@Nullable UUID buildingId) {
        String buildingFilter = buildingId != null ? " AND r.building_id = :buildingId" : "";
        String sql = """
                SELECT r.id AS room_id,
                       r.name AS room_name,
                       r.building_id,
                       r.capacity,
                       COALESCE(o.people_count, 0) AS people_count,
                       o.measured_at AS reading_at
                FROM room r
                LEFT JOIN room_current_occupancy o ON o.room_id = r.id
                WHERE r.deleted = FALSE
                """ + buildingFilter + "\nORDER BY r.name ASC, r.id ASC";
        JdbcClient.StatementSpec spec = jdbc.sql(sql);
        if (buildingId != null) {
            spec = spec.param("buildingId", buildingId);
        }
        return spec.query((rs, rowNum) -> {
            OffsetDateTime readingAt = rs.getObject("reading_at", OffsetDateTime.class);
            return new RoomOccupancyRow(
                    rs.getObject("room_id", UUID.class),
                    rs.getString("room_name"),
                    rs.getObject("building_id", UUID.class),
                    rs.getInt("capacity"),
                    rs.getInt("people_count"),
                    readingAt != null ? readingAt.toInstant() : null);
        }).list();
    }

    record RoomOccupancyRow(
            UUID roomId,
            String roomName,
            UUID buildingId,
            int capacity,
            int peopleCount,
            @Nullable Instant readingAt) {
    }
}

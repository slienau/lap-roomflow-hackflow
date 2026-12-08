package it.lap.roomflow.analytics.occupancy;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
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
}

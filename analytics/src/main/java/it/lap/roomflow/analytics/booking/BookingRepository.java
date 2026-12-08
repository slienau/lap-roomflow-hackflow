package it.lap.roomflow.analytics.booking;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class BookingRepository {

    private final JdbcClient jdbc;

    BookingRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void upsert(UUID id, UUID roomId, Instant startAt, Instant endAt,
                BookingStatus status, Instant createdAt, Instant updatedAt) {
        jdbc.sql("""
                INSERT INTO booking (id, room_id, start_at, end_at, status, created_at, updated_at)
                VALUES (:id, :roomId, :startAt, :endAt, :status, :createdAt, :updatedAt)
                ON CONFLICT (id) DO UPDATE SET
                    room_id = EXCLUDED.room_id,
                    start_at = EXCLUDED.start_at,
                    end_at = EXCLUDED.end_at,
                    status = EXCLUDED.status,
                    created_at = EXCLUDED.created_at,
                    updated_at = EXCLUDED.updated_at
                WHERE booking.updated_at <= EXCLUDED.updated_at
                """)
                .param("id", id)
                .param("roomId", roomId)
                .param("startAt", OffsetDateTime.ofInstant(startAt, ZoneOffset.UTC))
                .param("endAt", OffsetDateTime.ofInstant(endAt, ZoneOffset.UTC))
                .param("status", status.name())
                .param("createdAt", OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC))
                .param("updatedAt", OffsetDateTime.ofInstant(updatedAt, ZoneOffset.UTC))
                .update();
    }
}

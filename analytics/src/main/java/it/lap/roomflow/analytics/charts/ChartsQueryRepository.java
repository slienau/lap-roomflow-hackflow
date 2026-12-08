package it.lap.roomflow.analytics.charts;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Plain-SQL analytical queries for daily booking counts, booked-vs-used hours, and top rooms.
 */
@Repository
class ChartsQueryRepository {

    private final JdbcClient jdbc;

    ChartsQueryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Map<LocalDate, Long> countBookingsCreatedPerDay(
            Instant windowStart,
            Instant windowEnd,
            ZoneId campusTimezone,
            @Nullable UUID buildingId) {
        String roomJoin = buildingId != null ? " JOIN room r ON r.id = b.room_id" : "";
        String buildingFilter = buildingId != null ? " AND r.building_id = :buildingId" : "";
        // Deleted rooms and cancelled bookings still count in bookings-per-day (docs/services/analytics.md).
        String sql = """
                SELECT ((b.created_at AT TIME ZONE :tz)::date) AS booking_date,
                       COUNT(*) AS booking_count
                FROM booking b
                """ + roomJoin + "\nWHERE b.created_at >= :windowStart\n  AND b.created_at < :windowEnd"
                + buildingFilter + "\nGROUP BY booking_date";

        JdbcClient.StatementSpec spec = jdbc.sql(sql)
                .param("tz", campusTimezone.getId())
                .param("windowStart", OffsetDateTime.ofInstant(windowStart, ZoneOffset.UTC))
                .param("windowEnd", OffsetDateTime.ofInstant(windowEnd, ZoneOffset.UTC));
        spec = bindOptionalBuilding(spec, buildingId);

        return spec.query((rs, rowNum) -> Map.entry(
                        rs.getObject("booking_date", LocalDate.class),
                        rs.getLong("booking_count")))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    List<BookedVsUsedResponse> findBookedVsUsed(
            Instant windowStart,
            Instant windowEnd,
            @Nullable UUID buildingId) {
        String buildingFilter = buildingId != null ? " AND r.building_id = :buildingId" : "";
        String sql = """
                WITH booked AS (
                    SELECT b.room_id,
                           COALESCE(SUM(EXTRACT(EPOCH FROM (LEAST(b.end_at, :windowEnd) - GREATEST(b.start_at, :windowStart)))), 0) AS booked_seconds
                    FROM booking b
                    WHERE b.status <> 'CANCELLED'
                      AND b.start_at < :windowEnd
                      AND b.end_at > :windowStart
                    GROUP BY b.room_id
                ),
                used AS (
                    SELECT o.room_id,
                           COALESCE(SUM(o.occupied_seconds), 0) AS used_seconds
                    FROM occupancy_reading o
                    WHERE o.measured_at >= :windowStart
                      AND o.measured_at < :windowEnd
                    GROUP BY o.room_id
                )
                SELECT r.id AS room_id,
                       r.name AS room_name,
                       COALESCE(bk.booked_seconds, 0) / 3600.0 AS booked_hours,
                       COALESCE(u.used_seconds, 0) / 3600.0 AS used_hours
                FROM room r
                LEFT JOIN booked bk ON bk.room_id = r.id
                LEFT JOIN used u ON u.room_id = r.id
                WHERE r.deleted = FALSE
                """ + buildingFilter + "\nORDER BY r.name ASC, r.id ASC";

        JdbcClient.StatementSpec spec = jdbc.sql(sql)
                .param("windowStart", OffsetDateTime.ofInstant(windowStart, ZoneOffset.UTC))
                .param("windowEnd", OffsetDateTime.ofInstant(windowEnd, ZoneOffset.UTC));
        spec = bindOptionalBuilding(spec, buildingId);

        return spec.query((rs, rowNum) -> new BookedVsUsedResponse(
                        rs.getObject("room_id", UUID.class),
                        rs.getString("room_name"),
                        rs.getDouble("booked_hours"),
                        rs.getDouble("used_hours")))
                .list();
    }

    List<TopRoomRow> findTopRooms(
            Instant windowStart,
            Instant windowEnd,
            int limit,
            @Nullable UUID buildingId) {
        String buildingFilter = buildingId != null ? " AND r.building_id = :buildingId" : "";
        String sql = """
                WITH started_counts AS (
                    SELECT b.room_id,
                           COUNT(*) AS booking_count
                    FROM booking b
                    WHERE b.status <> 'CANCELLED'
                      AND b.start_at >= :windowStart
                      AND b.start_at < :windowEnd
                    GROUP BY b.room_id
                ),
                booked AS (
                    SELECT b.room_id,
                           COALESCE(SUM(EXTRACT(EPOCH FROM (LEAST(b.end_at, :windowEnd) - GREATEST(b.start_at, :windowStart)))), 0) AS booked_seconds
                    FROM booking b
                    WHERE b.status <> 'CANCELLED'
                      AND b.start_at < :windowEnd
                      AND b.end_at > :windowStart
                    GROUP BY b.room_id
                ),
                in_booking_used AS (
                    SELECT o.room_id,
                           COALESCE(SUM(o.occupied_seconds), 0) AS occupied_seconds
                    FROM occupancy_reading o
                    WHERE o.measured_at >= :windowStart
                      AND o.measured_at < :windowEnd
                      AND EXISTS (
                          SELECT 1
                          FROM booking b
                          WHERE b.room_id = o.room_id
                            AND b.status <> 'CANCELLED'
                            AND o.measured_at >= b.start_at
                            AND o.measured_at < b.end_at
                      )
                    GROUP BY o.room_id
                )
                SELECT r.id AS room_id,
                       r.name AS room_name,
                       COALESCE(sc.booking_count, 0) AS booking_count,
                       COALESCE(bk.booked_seconds, 0) AS booked_seconds,
                       COALESCE(ibu.occupied_seconds, 0) AS occupied_in_booking_seconds
                FROM room r
                LEFT JOIN started_counts sc ON sc.room_id = r.id
                LEFT JOIN booked bk ON bk.room_id = r.id
                LEFT JOIN in_booking_used ibu ON ibu.room_id = r.id
                WHERE r.deleted = FALSE
                """ + buildingFilter + "\nORDER BY booking_count DESC, booked_seconds DESC, r.name ASC, r.id ASC\nLIMIT :limit";

        JdbcClient.StatementSpec spec = jdbc.sql(sql)
                .param("windowStart", OffsetDateTime.ofInstant(windowStart, ZoneOffset.UTC))
                .param("windowEnd", OffsetDateTime.ofInstant(windowEnd, ZoneOffset.UTC))
                .param("limit", limit);
        spec = bindOptionalBuilding(spec, buildingId);

        return spec.query((rs, rowNum) -> new TopRoomRow(
                        rs.getObject("room_id", UUID.class),
                        rs.getString("room_name"),
                        rs.getLong("booking_count"),
                        rs.getDouble("booked_seconds"),
                        rs.getDouble("occupied_in_booking_seconds")))
                .list();
    }

    private static JdbcClient.StatementSpec bindOptionalBuilding(
            JdbcClient.StatementSpec spec, @Nullable UUID buildingId) {
        return buildingId != null ? spec.param("buildingId", buildingId) : spec;
    }

    record TopRoomRow(
            UUID roomId,
            String roomName,
            long bookingCount,
            double bookedSeconds,
            double occupiedInBookingSeconds) {
    }
}

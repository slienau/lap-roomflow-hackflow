package it.lap.roomflow.analytics.kpi;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Plain-SQL read queries over the analytics read model for KPI tile aggregations.
 */
@Repository
class KpiQueryRepository {

    private final JdbcClient jdbc;

    KpiQueryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    long countActiveRooms(@Nullable UUID buildingId) {
        String sql = "SELECT COUNT(*) FROM room r WHERE r.deleted = FALSE" + buildingFilter(buildingId);
        return bindOptionalBuilding(jdbc.sql(sql), buildingId)
                .query(Long.class)
                .single();
    }

    long countBookingsToday(Instant todayStart, Instant tomorrowStart, @Nullable UUID buildingId) {
        String sql = """
                SELECT COUNT(*)
                FROM booking b
                JOIN room r ON r.id = b.room_id
                WHERE r.deleted = FALSE
                  AND b.status <> 'CANCELLED'
                  AND b.start_at >= :todayStart
                  AND b.start_at < :tomorrowStart
                """ + buildingFilter(buildingId);
        return bindOptionalBuilding(jdbc.sql(sql)
                .param("todayStart", OffsetDateTime.ofInstant(todayStart, ZoneOffset.UTC))
                .param("tomorrowStart", OffsetDateTime.ofInstant(tomorrowStart, ZoneOffset.UTC)), buildingId)
                .query(Long.class)
                .single();
    }

    long countRoomsOccupiedNow(Instant freshCutoff, @Nullable UUID buildingId) {
        String sql = """
                SELECT COUNT(*)
                FROM room r
                JOIN room_current_occupancy o ON o.room_id = r.id
                WHERE r.deleted = FALSE
                  AND o.people_count >= 1
                  AND o.measured_at > :freshCutoff
                """ + buildingFilter(buildingId);
        return bindOptionalBuilding(jdbc.sql(sql)
                .param("freshCutoff", OffsetDateTime.ofInstant(freshCutoff, ZoneOffset.UTC)), buildingId)
                .query(Long.class)
                .single();
    }

    NoShowCounts countResolvedBookingsInWindow(Instant windowStart, Instant windowEnd, @Nullable UUID buildingId) {
        String sql = """
                SELECT COALESCE(SUM(CASE WHEN b.status = 'NO_SHOW' THEN 1 ELSE 0 END), 0) AS no_show_count,
                       COUNT(*) AS total_resolved
                FROM booking b
                JOIN room r ON r.id = b.room_id
                WHERE r.deleted = FALSE
                  AND b.status IN ('CHECKED_IN', 'NO_SHOW')
                  AND b.start_at >= :windowStart
                  AND b.start_at < :windowEnd
                """ + buildingFilter(buildingId);
        return bindOptionalBuilding(jdbc.sql(sql)
                .param("windowStart", OffsetDateTime.ofInstant(windowStart, ZoneOffset.UTC))
                .param("windowEnd", OffsetDateTime.ofInstant(windowEnd, ZoneOffset.UTC)), buildingId)
                .query((rs, rowNum) -> new NoShowCounts(
                        rs.getLong("no_show_count"),
                        rs.getLong("total_resolved")))
                .single();
    }

    private static String buildingFilter(@Nullable UUID buildingId) {
        return buildingId != null ? " AND r.building_id = :buildingId" : "";
    }

    private static JdbcClient.StatementSpec bindOptionalBuilding(
            JdbcClient.StatementSpec spec, @Nullable UUID buildingId) {
        return buildingId != null ? spec.param("buildingId", buildingId) : spec;
    }

    record NoShowCounts(long noShowCount, long totalResolved) {
    }
}

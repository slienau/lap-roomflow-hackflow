package it.lap.roomflow.analytics.kpi;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/**
 * Dashboard KPI summary returned by {@code GET /analytics/kpis}.
 */
public record KpisResponse(
        @Schema(description = "Active (non-deleted) rooms", example = "12")
        long rooms,
        @Schema(description = "Non-cancelled bookings starting today in the campus timezone", example = "18")
        long bookingsToday,
        @Schema(description = "Active rooms whose latest fresh reading reports at least one person", example = "5")
        long roomsOccupiedNow,
        @Schema(description = "Share of resolved bookings (CHECKED_IN or NO_SHOW) in the last 7 days that ended as NO_SHOW; null when none",
                example = "0.125", nullable = true)
        @Nullable Double noShowRate7d) {
}

package it.lap.roomflow.analytics.charts;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;

/**
 * Daily booking creation count returned by {@code GET /analytics/bookings-per-day}.
 */
public record BookingsPerDayResponse(
        @Schema(description = "Calendar date in the campus timezone", example = "2026-04-17")
        LocalDate date,
        @Schema(description = "Bookings created on that date (including cancelled bookings)", example = "14")
        long count) {
}

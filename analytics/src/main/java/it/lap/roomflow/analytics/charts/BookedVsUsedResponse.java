package it.lap.roomflow.analytics.charts;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * Booked versus actually occupied hours per active room returned by {@code GET /analytics/booked-vs-used}.
 */
public record BookedVsUsedResponse(
        @Schema(description = "Room identifier")
        UUID roomId,
        @Schema(description = "Room name", example = "A-101")
        String roomName,
        @Schema(description = "Total non-cancelled booked hours overlapping the window", example = "16.5")
        double bookedHours,
        @Schema(description = "Total occupied hours measured in the window", example = "11.25")
        double usedHours) {
}

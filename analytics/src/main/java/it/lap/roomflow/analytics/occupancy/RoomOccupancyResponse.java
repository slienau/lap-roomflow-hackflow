package it.lap.roomflow.analytics.occupancy;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Current occupancy snapshot for a single room returned by {@code GET /analytics/occupancy}.
 */
public record RoomOccupancyResponse(
        @Schema(description = "Room identifier")
        UUID roomId,
        @Schema(description = "Room name", example = "A-101")
        String roomName,
        @Schema(description = "Building identifier")
        UUID buildingId,
        @Schema(description = "Room seating capacity", example = "30")
        int capacity,
        @Schema(description = "Latest reported people count (0 if no reading yet)", example = "12")
        int peopleCount,
        @Schema(description = "Ratio of peopleCount to capacity; null if capacity <= 0", example = "0.4", nullable = true)
        @Nullable Double occupancyRatio,
        @Schema(description = "UTC timestamp of the latest reading; null if no reading yet", nullable = true)
        @Nullable Instant readingAt) {
}

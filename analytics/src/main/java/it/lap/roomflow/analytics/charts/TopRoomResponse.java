package it.lap.roomflow.analytics.charts;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Top-booked room row returned by {@code GET /analytics/top-rooms}.
 */
public record TopRoomResponse(
        @Schema(description = "Room identifier")
        UUID roomId,
        @Schema(description = "Room name", example = "A-101")
        String roomName,
        @Schema(description = "Non-cancelled bookings starting in the window", example = "9")
        long bookingCount,
        @Schema(description = "Total non-cancelled booked hours overlapping the window", example = "18.0")
        double bookedHours,
        @Schema(description = "Share of booked time during which the room was occupied inside bookings; null if bookedHours is 0",
                example = "0.75", nullable = true)
        @Nullable Double utilisation) {
}

package it.lap.roomflow.analytics.charts;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import it.lap.roomflow.analytics.web.ProblemExamples;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exposes dashboard chart series and top-room metrics for RoomFlow.
 */
@RestController
@RequestMapping("/analytics")
@Tag(name = "Analytics", description = "Read-model KPIs and occupancy metrics")
class ChartsController {

    private final ChartsService service;

    ChartsController(ChartsService service) {
        this.service = service;
    }

    @GetMapping("/bookings-per-day")
    @Operation(summary = "Get bookings created per day",
            description = "Returns one entry per day in the campus timezone, zero-filled and ordered oldest first.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Daily booking counts returned"),
            @ApiResponse(responseCode = "400", description = "Invalid query parameter",
                    content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class),
                            examples = {
                                    @ExampleObject(name = "out of range",
                                            value = ProblemExamples.BOOKINGS_PER_DAY_OUT_OF_RANGE),
                                    @ExampleObject(name = "invalid buildingId",
                                            value = ProblemExamples.BOOKINGS_PER_DAY_INVALID_BUILDING_ID)}))
    })
    List<BookingsPerDayResponse> getBookingsPerDay(
            @Parameter(description = "Number of days to include (1-365)")
            @RequestParam(defaultValue = "14") @Min(1) @Max(365) int days,
            @Parameter(description = "Optional building ID filter")
            @RequestParam(required = false) @Nullable UUID buildingId) {
        return service.getBookingsPerDay(days, buildingId);
    }

    @GetMapping("/booked-vs-used")
    @Operation(summary = "Get booked vs used hours per room",
            description = "Returns non-cancelled booked hours and measured occupied hours per active room.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Booked vs used series returned"),
            @ApiResponse(responseCode = "400", description = "Invalid query parameter",
                    content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class),
                            examples = {
                                    @ExampleObject(name = "out of range",
                                            value = ProblemExamples.BOOKED_VS_USED_OUT_OF_RANGE),
                                    @ExampleObject(name = "invalid buildingId",
                                            value = ProblemExamples.BOOKED_VS_USED_INVALID_BUILDING_ID)}))
    })
    List<BookedVsUsedResponse> getBookedVsUsed(
            @Parameter(description = "Lookback window in days (1-365)")
            @RequestParam(defaultValue = "7") @Min(1) @Max(365) int days,
            @Parameter(description = "Optional building ID filter")
            @RequestParam(required = false) @Nullable UUID buildingId) {
        return service.getBookedVsUsed(days, buildingId);
    }

    @GetMapping("/top-rooms")
    @Operation(summary = "Get top-booked rooms",
            description = "Returns active rooms ordered by booking count then booked hours, with query-time utilisation inside bookings.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Top rooms returned"),
            @ApiResponse(responseCode = "400", description = "Invalid query parameter",
                    content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class),
                            examples = {
                                    @ExampleObject(name = "out of range",
                                            value = ProblemExamples.TOP_ROOMS_OUT_OF_RANGE),
                                    @ExampleObject(name = "invalid buildingId",
                                            value = ProblemExamples.TOP_ROOMS_INVALID_BUILDING_ID)}))
    })
    List<TopRoomResponse> getTopRooms(
            @Parameter(description = "Lookback window in days (1-365)")
            @RequestParam(defaultValue = "7") @Min(1) @Max(365) int days,
            @Parameter(description = "Maximum number of rooms to return (1-100)")
            @RequestParam(defaultValue = "5") @Min(1) @Max(100) int limit,
            @Parameter(description = "Optional building ID filter")
            @RequestParam(required = false) @Nullable UUID buildingId) {
        return service.getTopRooms(days, limit, buildingId);
    }
}

package it.lap.roomflow.analytics.occupancy;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import it.lap.roomflow.analytics.web.ProblemExamples;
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
 * Exposes live per-room occupancy snapshots for RoomFlow.
 */
@RestController
@RequestMapping("/analytics")
@Tag(name = "Analytics", description = "Read-model KPIs and occupancy metrics")
class LiveOccupancyController {

    private final LiveOccupancyService service;

    LiveOccupancyController(LiveOccupancyService service) {
        this.service = service;
    }

    @GetMapping("/occupancy")
    @Operation(summary = "Get live room occupancy", description = "Returns the latest occupancy snapshot for each active room.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Occupancy snapshots returned"),
            @ApiResponse(responseCode = "400", description = "Invalid query parameter",
                    content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class),
                            examples = @ExampleObject(value = ProblemExamples.OCCUPANCY_INVALID_BUILDING_ID)))
    })
    List<RoomOccupancyResponse> getLiveOccupancy(
            @Parameter(description = "Optional building ID filter")
            @RequestParam(required = false) @Nullable UUID buildingId) {
        return service.getLiveOccupancy(buildingId);
    }
}

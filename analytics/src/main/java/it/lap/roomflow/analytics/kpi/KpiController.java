package it.lap.roomflow.analytics.kpi;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import it.lap.roomflow.analytics.web.ProblemExamples;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exposes dashboard KPI tile metrics for RoomFlow.
 */
@RestController
@RequestMapping("/analytics")
@Tag(name = "Analytics", description = "Read-model KPIs and occupancy metrics")
class KpiController {

    private final KpiService service;

    KpiController(KpiService service) {
        this.service = service;
    }

    @GetMapping("/kpis")
    @Operation(summary = "Get KPI tile metrics", description = "Returns room count, today's bookings, live occupied rooms, and 7-day no-show rate.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "KPI summary returned"),
            @ApiResponse(responseCode = "400", description = "Invalid query parameter",
                    content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class),
                            examples = @ExampleObject(value = ProblemExamples.KPIS_INVALID_BUILDING_ID)))
    })
    KpisResponse getKpis(
            @Parameter(description = "Optional building ID filter")
            @RequestParam(required = false) @Nullable UUID buildingId) {
        return service.getKpis(buildingId);
    }
}

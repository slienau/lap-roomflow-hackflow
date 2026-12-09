package it.lap.roomflow.analytics.stream;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Exposes the Server-Sent Events stream of read-model change signals for the dashboard.
 */
@RestController
@RequestMapping("/analytics")
@Tag(name = "Analytics", description = "Read-model KPIs and occupancy metrics")
class ChangeSignalController {

    private final ChangeSignalStreamService streamService;

    ChangeSignalController(ChangeSignalStreamService streamService) {
        this.streamService = streamService;
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(
            summary = "Stream live change signals",
            description = "Server-Sent Events stream of coalesced change signals: rooms-changed, bookings-changed, "
                    + "and occupancy-changed. Carries no domain data; clients reload affected widgets over REST.")
    @ApiResponse(
            responseCode = "200",
            description = "SSE stream opened",
            content = @Content(
                    mediaType = MediaType.TEXT_EVENT_STREAM_VALUE,
                    schema = @Schema(type = "string")))
    SseEmitter stream() {
        return streamService.subscribe();
    }
}

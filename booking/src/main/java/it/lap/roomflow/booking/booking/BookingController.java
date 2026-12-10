package it.lap.roomflow.booking.booking;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The bookings API (docs/services/booking.md#api); errors are Problem Details (docs/api.md#error-body). */
@RestController
@RequestMapping("/bookings")
@Tag(name = "Bookings", description = "Room bookings. Deleting a booking cancels it; the record stays.")
class BookingController {

    private static final String PROBLEM_JSON = "application/problem+json";

    private final BookingService service;

    BookingController(BookingService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "List bookings",
            description = "Bookings of every status, ordered by start. All filters are optional; from and to select "
                    + "the bookings that overlap [from, to).")
    @ApiResponse(responseCode = "200", description = "The matching bookings, possibly none")
    @ApiResponse(responseCode = "400", description = "A query parameter has the wrong type",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(value = ProblemExamples.INVALID_QUERY)))
    List<BookingResponse> list(
            @Parameter(description = "Only bookings of this room") @RequestParam(required = false) UUID roomId,
            @Parameter(description = "Only bookings that end after this UTC instant",
                    example = "2026-12-09T00:00:00Z")
            @RequestParam(required = false) Instant from,
            @Parameter(description = "Only bookings that start before this UTC instant",
                    example = "2026-12-10T00:00:00Z")
            @RequestParam(required = false) Instant to) {
        return service.list(roomId, from, to).stream().map(BookingResponse::from).toList();
    }

    @PostMapping
    @Operation(summary = "Create a booking",
            description = "The booking is created as CONFIRMED if the room holds expectedAttendees and no other "
                    + "active booking of the room overlaps it; back-to-back bookings are allowed.")
    @ApiResponse(responseCode = "201",
            description = "Created; Location is the new booking's URI, relative to the request URI")
    @ApiResponse(responseCode = "400",
            description = "Invalid fields, errors lists each; code UNKNOWN_ROOM if the room is unknown or deleted",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class),
                    examples = {
                            @ExampleObject(name = "validation", value = ProblemExamples.VALIDATION),
                            @ExampleObject(name = "unreadable value", value = ProblemExamples.UNREADABLE_VALUE),
                            @ExampleObject(name = "unknown room", value = ProblemExamples.UNKNOWN_ROOM)}))
    @ApiResponse(responseCode = "409",
            description = "A business rule rejects the booking, checked in this order: code CAPACITY_EXCEEDED if "
                    + "expectedAttendees exceeds the room's capacity, code BOOKING_OVERLAP if another CONFIRMED or "
                    + "CHECKED_IN booking of the room overlaps [start, end)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class),
                    examples = {
                            @ExampleObject(name = "capacity exceeded", value = ProblemExamples.CAPACITY_EXCEEDED),
                            @ExampleObject(name = "booking overlap", value = ProblemExamples.BOOKING_OVERLAP)}))
    ResponseEntity<BookingResponse> create(@RequestBody BookingRequest request) {
        BookingResponse created = BookingResponse.from(service.create(request));
        // Relative (RFC 9110 §10.2.2): the client resolves it against the URI it called, so it is right directly
        // (/bookings → /bookings/{id}) and through the gateway (/api/bookings → /api/bookings/{id}), where an
        // absolute URI built here would name booking-service's internal address.
        URI location = URI.create("bookings/" + created.id());
        return ResponseEntity.created(location).body(created);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a booking", description = "Cancelled bookings are returned too.")
    @ApiResponse(responseCode = "200", description = "The booking")
    @ApiResponse(responseCode = "400", description = "The id is not a UUID",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(value = ProblemExamples.INVALID_ID)))
    @ApiResponse(responseCode = "404", description = "No booking with this id",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(value = ProblemExamples.NOT_FOUND)))
    BookingResponse get(@PathVariable UUID id) {
        return BookingResponse.from(service.get(id));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Change or cancel a booking",
            description = "Replaces the writable fields of a CONFIRMED booking; capacity and overlap are "
                    + "checked again, even if only the title changes. roomId cannot change. With status CANCELLED, "
                    + "the booking is cancelled like DELETE; every other field may be missing or invalid, but must "
                    + "still be readable.")
    @ApiResponse(responseCode = "200", description = "The changed or cancelled booking")
    @ApiResponse(responseCode = "400",
            description = "Invalid fields, errors lists each (a changed roomId too); code UNKNOWN_ROOM if the room "
                    + "is deleted",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class),
                    examples = {
                            @ExampleObject(name = "validation", value = ProblemExamples.UPDATE_VALIDATION),
                            @ExampleObject(name = "unknown room", value = ProblemExamples.UPDATE_UNKNOWN_ROOM),
                            @ExampleObject(name = "invalid id", value = ProblemExamples.INVALID_ID)}))
    @ApiResponse(responseCode = "404", description = "No booking with this id",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(value = ProblemExamples.NOT_FOUND)))
    @ApiResponse(responseCode = "409",
            description = "Checked in this order: code ILLEGAL_STATUS_TRANSITION if the booking is not CONFIRMED, "
                    + "code CAPACITY_EXCEEDED if expectedAttendees exceeds the room's current capacity, code "
                    + "BOOKING_OVERLAP if another CONFIRMED or CHECKED_IN booking of the room overlaps [start, end)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class),
                    examples = {
                            @ExampleObject(name = "illegal status transition",
                                    value = ProblemExamples.ILLEGAL_STATUS_TRANSITION),
                            @ExampleObject(name = "capacity exceeded",
                                    value = ProblemExamples.UPDATE_CAPACITY_EXCEEDED),
                            @ExampleObject(name = "booking overlap", value = ProblemExamples.UPDATE_BOOKING_OVERLAP)}))
    BookingResponse update(@PathVariable UUID id, @RequestBody BookingUpdateRequest request) {
        // A cancelling PUT ignores every other field (booking.md#api), so the body is validated by the service, not
        // with @Valid.
        if (request.status() == BookingStatus.CANCELLED) {
            return BookingResponse.from(service.cancel(id));
        }
        return BookingResponse.from(service.update(id, request));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Cancel a booking",
            description = "Sets the status to CANCELLED; the booking is still returned by GET (ADR 0008).")
    @ApiResponse(responseCode = "204", description = "Cancelled")
    @ApiResponse(responseCode = "400", description = "The id is not a UUID",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(value = ProblemExamples.INVALID_ID)))
    @ApiResponse(responseCode = "404", description = "No booking with this id",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(value = ProblemExamples.NOT_FOUND)))
    @ApiResponse(responseCode = "409", description = "code ILLEGAL_STATUS_TRANSITION: the booking is not CONFIRMED",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(value = ProblemExamples.ILLEGAL_STATUS_TRANSITION)))
    void cancel(@PathVariable UUID id) {
        service.cancel(id);
    }
}

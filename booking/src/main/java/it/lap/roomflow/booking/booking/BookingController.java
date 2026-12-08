package it.lap.roomflow.booking.booking;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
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
    private final Validator validator;

    BookingController(BookingService service, Validator validator) {
        this.service = service;
        this.validator = validator;
    }

    @GetMapping
    @Operation(summary = "List bookings",
            description = "Bookings of every status, ordered by start. All filters are optional; from and to select "
                    + "the bookings that overlap [from, to).")
    @ApiResponse(responseCode = "200", description = "The matching bookings, possibly none")
    @ApiResponse(responseCode = "400", description = "A query parameter has the wrong type",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    List<BookingResponse> list(
            @Parameter(description = "Only bookings of this room") @RequestParam(required = false) UUID roomId,
            @Parameter(description = "Only bookings that end after this UTC instant", example = "2026-12-09T00:00:00Z")
            @RequestParam(required = false) Instant from,
            @Parameter(description = "Only bookings that start before this UTC instant", example = "2026-12-10T00:00:00Z")
            @RequestParam(required = false) Instant to) {
        return service.list(roomId, from, to).stream().map(BookingResponse::from).toList();
    }

    @PostMapping
    @Operation(summary = "Create a booking", description = "The booking is created as CONFIRMED.")
    @ApiResponse(responseCode = "201", description = "Created; Location is the new booking's URI, relative to the request URI")
    @ApiResponse(responseCode = "400", description = "Invalid fields (errors lists each), or code UNKNOWN_ROOM",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    ResponseEntity<BookingResponse> create(@Valid @RequestBody BookingRequest request) {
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
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No booking with this id",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    BookingResponse get(@PathVariable UUID id) {
        return BookingResponse.from(service.get(id));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Change or cancel a booking",
            description = "Replaces the writable fields of a CONFIRMED booking. roomId cannot change. "
                    + "With status CANCELLED, the booking is cancelled like DELETE and every other field is ignored.")
    @ApiResponse(responseCode = "200", description = "The changed or cancelled booking")
    @ApiResponse(responseCode = "400", description = "Invalid fields (errors lists each, including a changed roomId), "
            + "or code UNKNOWN_ROOM",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No booking with this id",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "code ILLEGAL_STATUS_TRANSITION: the booking is not CONFIRMED",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    BookingResponse update(@PathVariable UUID id, @RequestBody BookingUpdateRequest request) {
        if (request.status() == BookingStatus.CANCELLED) {
            return BookingResponse.from(service.cancel(id));
        }
        validate(request);
        return BookingResponse.from(service.update(id, request));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Cancel a booking",
            description = "Sets the status to CANCELLED; the booking is still returned by GET (ADR 0008).")
    @ApiResponse(responseCode = "204", description = "Cancelled")
    @ApiResponse(responseCode = "400", description = "The id is not a UUID",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No booking with this id",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "code ILLEGAL_STATUS_TRANSITION: the booking is not CONFIRMED",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    void cancel(@PathVariable UUID id) {
        service.cancel(id);
    }

    /**
     * Bean Validation for a PUT that changes fields. Not {@code @Valid}: a cancelling PUT must pass with any other
     * field missing (booking.md#api).
     */
    private void validate(BookingUpdateRequest request) {
        List<FieldViolation> violations = new ArrayList<>();
        for (ConstraintViolation<BookingUpdateRequest> violation : validator.validate(request)) {
            violations.add(new FieldViolation(violation.getPropertyPath().toString(), violation.getMessage()));
        }
        if (request.status() != null && request.status() != BookingStatus.CONFIRMED) {
            violations.add(new FieldViolation("status", "may only be CANCELLED, or CONFIRMED to keep the status"));
        }
        if (!violations.isEmpty()) {
            violations.sort(Comparator.comparing(FieldViolation::field));
            throw new InvalidBookingException(violations);
        }
    }
}

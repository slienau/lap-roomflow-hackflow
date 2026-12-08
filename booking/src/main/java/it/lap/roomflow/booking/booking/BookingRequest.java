package it.lap.roomflow.booking.booking;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

/** Body of {@code POST /bookings} (docs/services/booking.md#api). Cross-field rules are checked by the service. */
@Schema(description = "A new booking. It is created as CONFIRMED.")
public record BookingRequest(
        @Schema(description = "A room that exists and is not deleted", example = "00000000-0000-4000-a000-000000000101")
        @NotNull UUID roomId,
        @Schema(description = "E-mail address of the organizer", example = "ada.lovelace@campus.example")
        @NotBlank @Email String organizer,
        @Schema(example = "Distributed Systems Lecture")
        @NotBlank @Size(max = 200) String title,
        @Schema(description = "UTC instant, at most 1 minute in the past", example = "2026-12-09T10:00:00Z")
        @NotNull Instant start,
        @Schema(description = "UTC instant after start; the interval is half-open [start, end)",
                example = "2026-12-09T11:30:00Z")
        @NotNull Instant end,
        @Schema(example = "80")
        @NotNull @Min(1) Integer expectedAttendees) {
}

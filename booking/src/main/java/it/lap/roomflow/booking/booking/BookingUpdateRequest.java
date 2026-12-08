package it.lap.roomflow.booking.booking;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

/**
 * Body of {@code PUT /bookings/{id}} (docs/services/booking.md#api). With {@code status = CANCELLED} every other
 * field is ignored and not validated, so the service validates this record itself instead of the controller using
 * {@code @Valid}. Every value must still be readable: binding happens before {@code status} is looked at.
 */
@Schema(description = "All writable fields of a booking. With status CANCELLED, the booking is cancelled and every "
        + "other field may be missing or invalid, but must still be readable (no malformed UUID, time or number).")
public record BookingUpdateRequest(
        @Schema(description = "Must equal the booking's roomId; to move a booking, cancel it and create a new one",
                example = "00000000-0000-4000-a000-000000000101")
        @NotNull UUID roomId,
        @Schema(description = "E-mail address of the organizer", example = "ada.lovelace@campus.example")
        @NotBlank @Email String organizer,
        @Schema(example = "Distributed Systems Lecture")
        @NotBlank @Size(max = 200) String title,
        @Schema(description = "UTC instant; if changed, at most 1 minute in the past", example = "2026-12-09T10:00:00Z")
        @NotNull Instant start,
        @Schema(description = "UTC instant after start", example = "2026-12-09T11:30:00Z")
        @NotNull Instant end,
        @Schema(example = "80")
        @NotNull @Min(1) Integer expectedAttendees,
        @Schema(description = "Optional. CANCELLED cancels the booking; absent or CONFIRMED changes the fields; "
                + "any other value is rejected", nullable = true, example = "CONFIRMED")
        BookingStatus status) {
}

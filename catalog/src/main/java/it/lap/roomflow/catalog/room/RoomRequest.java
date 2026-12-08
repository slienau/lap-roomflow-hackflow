package it.lap.roomflow.catalog.room;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** Body of {@code POST /rooms} and {@code PUT /rooms/{id}}. */
public record RoomRequest(
        @Schema(example = "00000000-0000-4000-a000-0000000000b1")
        @NotNull
        UUID buildingId,

        @Schema(example = "A-101 Lecture Hall")
        @NotBlank @Size(max = 100)
        String name,

        @Schema(example = "120")
        @NotNull @Min(1) @Max(1000)
        Integer capacity,

        @Schema(example = "LECTURE")
        @NotNull
        RoomType type,

        // Required like every writable field (docs/api.md: PUT bodies contain all writable fields); may be [].
        @ArraySchema(schema = @Schema(example = "projector"), arraySchema = @Schema(description = "May be empty"))
        @NotNull
        List<@NotBlank String> equipment) {
}

package it.lap.roomflow.catalog.building;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body of {@code POST /buildings} and {@code PUT /buildings/{id}}. */
public record BuildingRequest(
        @Schema(example = "Main Building")
        @NotBlank @Size(max = 100)
        String name,

        @Schema(example = "Via Roma 1, 39100 Bolzano")
        @NotBlank
        String address) {
}

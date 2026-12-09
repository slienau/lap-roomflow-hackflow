package it.lap.roomflow.catalog.building;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

public record BuildingResponse(
        @Schema(example = "00000000-0000-4000-a000-0000000000b1")
        UUID id,

        @Schema(example = "Main Building")
        String name,

        @Schema(example = "Via Roma 1, 39100 Bolzano")
        String address) {

    static BuildingResponse from(Building building) {
        return new BuildingResponse(building.getId(), building.getName(), building.getAddress());
    }
}

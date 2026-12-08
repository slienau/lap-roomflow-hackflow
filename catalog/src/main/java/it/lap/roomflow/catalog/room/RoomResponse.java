package it.lap.roomflow.catalog.room;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** Same fields as the room snapshot in the catalog.rooms events (contracts/events/room-created.json). */
public record RoomResponse(
        @Schema(example = "00000000-0000-4000-a000-000000000101")
        UUID id,

        @Schema(example = "00000000-0000-4000-a000-0000000000b1")
        UUID buildingId,

        @Schema(example = "A-101 Lecture Hall")
        String name,

        @Schema(example = "120")
        int capacity,

        @Schema(example = "LECTURE")
        RoomType type,

        @ArraySchema(schema = @Schema(example = "projector"))
        List<String> equipment) {

    static RoomResponse from(Room room) {
        return new RoomResponse(room.getId(), room.getBuildingId(), room.getName(), room.getCapacity(),
                room.getType(), room.getEquipment());
    }
}

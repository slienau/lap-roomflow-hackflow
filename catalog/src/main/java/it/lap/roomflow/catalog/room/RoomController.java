package it.lap.roomflow.catalog.room;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import it.lap.roomflow.catalog.error.ProblemExamples;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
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
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@Tag(name = "Rooms")
@RestController
@RequestMapping("/rooms")
public class RoomController {

    private final RoomService roomService;

    public RoomController(RoomService roomService) {
        this.roomService = roomService;
    }

    @Operation(summary = "List rooms; all filters are optional and combinable")
    @ApiResponse(responseCode = "200", description = "Matching rooms, sorted by name")
    @ApiResponse(responseCode = "400", description = "A filter has the wrong type", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
            examples = @ExampleObject(name = "invalid filter", value = ProblemExamples.INVALID_FILTER)))
    @GetMapping
    public List<RoomResponse> search(
            @Parameter(description = "Only rooms in this building", example = "00000000-0000-4000-a000-0000000000b1")
            @RequestParam(required = false) @Nullable UUID buildingId,
            @Parameter(description = "Only rooms with at least this capacity", example = "20")
            @RequestParam(required = false) @Nullable Integer minCapacity,
            @Parameter(description = "Only rooms of this type", example = "LAB")
            @RequestParam(required = false) @Nullable RoomType type) {
        return roomService.search(buildingId, minCapacity, type);
    }

    @Operation(summary = "Create a room")
    @ApiResponse(responseCode = "201", description = "Room created")
    @ApiResponse(responseCode = "400", description = "Invalid input or unknown buildingId", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
            examples = @ExampleObject(value = ProblemExamples.ROOM_VALIDATION)))
    @ApiResponse(responseCode = "409", description = "The building already has a room with this name",
            content = @Content(
                    mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(value = ProblemExamples.ROOM_NAME_TAKEN)))
    @PostMapping
    public ResponseEntity<RoomResponse> create(@Valid @RequestBody RoomRequest request) {
        RoomResponse created = roomService.create(request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}").buildAndExpand(created.id()).toUri();
        return ResponseEntity.created(location).body(created);
    }

    @Operation(summary = "Get one room")
    @ApiResponse(responseCode = "200", description = "The room")
    @ApiResponse(responseCode = "400", description = "The id is not a UUID", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
            examples = @ExampleObject(name = "invalid id", value = ProblemExamples.INVALID_ID)))
    @ApiResponse(responseCode = "404", description = "Unknown room", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
            examples = @ExampleObject(value = ProblemExamples.ROOM_NOT_FOUND)))
    @GetMapping("/{id}")
    public RoomResponse findById(@PathVariable UUID id) {
        return roomService.findById(id);
    }

    @Operation(summary = "Replace a room's building, name, capacity, type and equipment")
    @ApiResponse(responseCode = "200", description = "Room updated")
    @ApiResponse(responseCode = "400", description = "Invalid input, unknown buildingId or an id that is not a UUID",
            content = @Content(
                    mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
                    examples = {
                            @ExampleObject(name = "validation", value = ProblemExamples.ROOM_VALIDATION),
                            @ExampleObject(name = "invalid id", value = ProblemExamples.INVALID_ID)}))
    @ApiResponse(responseCode = "404", description = "Unknown room", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
            examples = @ExampleObject(value = ProblemExamples.ROOM_NOT_FOUND)))
    @ApiResponse(responseCode = "409", description = "The building already has a room with this name",
            content = @Content(
                    mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(value = ProblemExamples.ROOM_NAME_TAKEN)))
    @PutMapping("/{id}")
    public RoomResponse update(@PathVariable UUID id, @Valid @RequestBody RoomRequest request) {
        return roomService.update(id, request);
    }

    @Operation(summary = "Delete a room (hard delete)")
    @ApiResponse(responseCode = "204", description = "Room deleted")
    @ApiResponse(responseCode = "400", description = "The id is not a UUID", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
            examples = @ExampleObject(name = "invalid id", value = ProblemExamples.INVALID_ID)))
    @ApiResponse(responseCode = "404", description = "Unknown room", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
            examples = @ExampleObject(value = ProblemExamples.ROOM_NOT_FOUND)))
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        roomService.delete(id);
    }
}

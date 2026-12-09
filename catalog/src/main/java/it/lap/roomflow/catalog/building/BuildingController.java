package it.lap.roomflow.catalog.building;

import io.swagger.v3.oas.annotations.Operation;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@Tag(name = "Buildings")
@RestController
@RequestMapping("/buildings")
public class BuildingController {

    private final BuildingService buildingService;

    public BuildingController(BuildingService buildingService) {
        this.buildingService = buildingService;
    }

    @Operation(summary = "List all buildings")
    @GetMapping
    public List<BuildingResponse> findAll() {
        return buildingService.findAll();
    }

    @Operation(summary = "Create a building")
    @ApiResponse(responseCode = "201", description = "Building created")
    @ApiResponse(responseCode = "400", description = "Invalid input", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
            examples = @ExampleObject(value = ProblemExamples.VALIDATION)))
    @PostMapping
    public ResponseEntity<BuildingResponse> create(@Valid @RequestBody BuildingRequest request) {
        BuildingResponse created = buildingService.create(request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}").buildAndExpand(created.id()).toUri();
        return ResponseEntity.created(location).body(created);
    }

    @Operation(summary = "Get one building")
    @ApiResponse(responseCode = "200", description = "The building")
    @ApiResponse(responseCode = "400", description = "The id is not a UUID", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
            examples = @ExampleObject(name = "invalid id", value = ProblemExamples.INVALID_ID)))
    @ApiResponse(responseCode = "404", description = "Unknown building", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
            examples = @ExampleObject(value = ProblemExamples.NOT_FOUND)))
    @GetMapping("/{id}")
    public BuildingResponse findById(@PathVariable UUID id) {
        return buildingService.findById(id);
    }

    @Operation(summary = "Replace a building's name and address")
    @ApiResponse(responseCode = "200", description = "Building updated")
    @ApiResponse(responseCode = "400", description = "Invalid input or an id that is not a UUID", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
            examples = {
                    @ExampleObject(name = "validation", value = ProblemExamples.VALIDATION),
                    @ExampleObject(name = "invalid id", value = ProblemExamples.INVALID_ID)}))
    @ApiResponse(responseCode = "404", description = "Unknown building", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
            examples = @ExampleObject(value = ProblemExamples.NOT_FOUND)))
    @PutMapping("/{id}")
    public BuildingResponse update(@PathVariable UUID id, @Valid @RequestBody BuildingRequest request) {
        return buildingService.update(id, request);
    }

    @Operation(summary = "Delete a building that has no rooms")
    @ApiResponse(responseCode = "204", description = "Building deleted")
    @ApiResponse(responseCode = "400", description = "The id is not a UUID", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
            examples = @ExampleObject(name = "invalid id", value = ProblemExamples.INVALID_ID)))
    @ApiResponse(responseCode = "404", description = "Unknown building", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
            examples = @ExampleObject(value = ProblemExamples.NOT_FOUND)))
    @ApiResponse(responseCode = "409", description = "The building still has rooms", content = @Content(
            mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class),
            examples = @ExampleObject(value = ProblemExamples.BUILDING_NOT_EMPTY)))
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        buildingService.delete(id);
    }
}

package it.lap.roomflow.catalog.building;

import it.lap.roomflow.catalog.error.BusinessRuleException;
import it.lap.roomflow.catalog.error.NotFoundException;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BuildingService {

    private static final Logger log = LoggerFactory.getLogger(BuildingService.class);

    private final BuildingRepository buildings;

    public BuildingService(BuildingRepository buildings) {
        this.buildings = buildings;
    }

    @Transactional(readOnly = true)
    public List<BuildingResponse> findAll() {
        return buildings.findAll().stream().map(BuildingResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public BuildingResponse findById(UUID id) {
        return BuildingResponse.from(getOrThrow(id));
    }

    @Transactional
    public BuildingResponse create(BuildingRequest request) {
        Building building = buildings.save(new Building(UUID.randomUUID(), request.name(), request.address()));
        log.info("Building {} created", building.getId());
        return BuildingResponse.from(building);
    }

    @Transactional
    public BuildingResponse update(UUID id, BuildingRequest request) {
        Building building = getOrThrow(id);
        building.update(request.name(), request.address());
        log.info("Building {} updated", id);
        return BuildingResponse.from(building);
    }

    /** Rooms must be deleted first (docs/PLAN.md#decisions, decision 4). */
    @Transactional
    public void delete(UUID id) {
        Building building = getOrThrow(id);
        if (buildings.hasRooms(id)) {
            throw buildingNotEmpty(building);
        }
        try {
            buildings.delete(building);
            // Flush here: a room created between the check and the delete makes the room.building_id
            // foreign key fail now, inside this try, instead of as a 500 at commit.
            buildings.flush();
        } catch (DataIntegrityViolationException e) {
            throw buildingNotEmpty(building);
        }
        log.info("Building {} deleted", id);
    }

    private static BusinessRuleException buildingNotEmpty(Building building) {
        return new BusinessRuleException("BUILDING_NOT_EMPTY",
                "Building " + building.getName() + " (" + building.getId() + ") still has rooms; delete them first");
    }

    private Building getOrThrow(UUID id) {
        return buildings.findById(id)
                .orElseThrow(() -> new NotFoundException("Building " + id + " does not exist"));
    }
}

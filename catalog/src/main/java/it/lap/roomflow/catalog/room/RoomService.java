package it.lap.roomflow.catalog.room;

import it.lap.roomflow.catalog.building.BuildingRepository;
import it.lap.roomflow.catalog.error.BusinessRuleException;
import it.lap.roomflow.catalog.error.InvalidFieldException;
import it.lap.roomflow.catalog.error.NotFoundException;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RoomService {

    private static final Logger log = LoggerFactory.getLogger(RoomService.class);

    private final RoomRepository rooms;
    private final BuildingRepository buildings;

    public RoomService(RoomRepository rooms, BuildingRepository buildings) {
        this.rooms = rooms;
        this.buildings = buildings;
    }

    @Transactional(readOnly = true)
    public List<RoomResponse> search(@Nullable UUID buildingId, @Nullable Integer minCapacity, @Nullable RoomType type) {
        return rooms.search(buildingId, minCapacity, type).stream().map(RoomResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public RoomResponse findById(UUID id) {
        return RoomResponse.from(getOrThrow(id));
    }

    @Transactional
    public RoomResponse create(RoomRequest request) {
        requireBuilding(request.buildingId());
        if (rooms.existsByBuildingIdAndName(request.buildingId(), request.name())) {
            throw duplicateName(request);
        }
        Room room = new Room(UUID.randomUUID(), request.buildingId(), request.name(), request.capacity(),
                request.type(), request.equipmentOrEmpty());
        saveAndFlush(room, request);
        // ROOM_CREATED goes into the outbox here (#13).
        log.info("Room {} created in building {}", room.getId(), room.getBuildingId());
        return RoomResponse.from(room);
    }

    @Transactional
    public RoomResponse update(UUID id, RoomRequest request) {
        Room room = getOrThrow(id);
        requireBuilding(request.buildingId());
        if (rooms.existsByBuildingIdAndNameAndIdNot(request.buildingId(), request.name(), id)) {
            throw duplicateName(request);
        }
        room.update(request.buildingId(), request.name(), request.capacity(), request.type(),
                request.equipmentOrEmpty());
        saveAndFlush(room, request);
        // ROOM_UPDATED goes into the outbox here (#13).
        log.info("Room {} updated", id);
        return RoomResponse.from(room);
    }

    /** Hard delete; booking cancels the room's open bookings when it sees ROOM_DELETED (catalog.md#api). */
    @Transactional
    public void delete(UUID id) {
        Room room = getOrThrow(id);
        rooms.delete(room);
        // ROOM_DELETED goes into the outbox here (#13).
        log.info("Room {} deleted", id);
    }

    /**
     * The checks above can race with a concurrent request; the database constraints (unique name per building,
     * foreign key to building) catch that. Flushing here turns the violation into the same 409/400 instead of a 500.
     */
    private void saveAndFlush(Room room, RoomRequest request) {
        try {
            rooms.saveAndFlush(room);
        } catch (DataIntegrityViolationException e) {
            // The failed transaction cannot run another query, so tell the two constraints apart by name (V2).
            if (String.valueOf(e.getMostSpecificCause().getMessage()).contains("room_name_unique_in_building")) {
                throw duplicateName(request);
            }
            throw new InvalidFieldException("buildingId", "building " + request.buildingId() + " does not exist");
        }
    }

    private void requireBuilding(UUID buildingId) {
        if (!buildings.existsById(buildingId)) {
            throw new InvalidFieldException("buildingId", "building " + buildingId + " does not exist");
        }
    }

    private static BusinessRuleException duplicateName(RoomRequest request) {
        return new BusinessRuleException(
                "Building " + request.buildingId() + " already has a room named " + request.name());
    }

    private Room getOrThrow(UUID id) {
        return rooms.findById(id).orElseThrow(() -> new NotFoundException("Room " + id + " does not exist"));
    }
}

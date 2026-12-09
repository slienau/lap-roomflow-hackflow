package it.lap.roomflow.catalog.room;

import it.lap.roomflow.catalog.building.BuildingRepository;
import it.lap.roomflow.catalog.error.BusinessRuleException;
import it.lap.roomflow.catalog.error.InvalidFieldException;
import it.lap.roomflow.catalog.error.NotFoundException;
import it.lap.roomflow.catalog.outbox.Outbox;
import java.time.Clock;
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
    private final Outbox outbox;
    private final Clock clock;

    public RoomService(RoomRepository rooms, BuildingRepository buildings, Outbox outbox, Clock clock) {
        this.rooms = rooms;
        this.buildings = buildings;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<RoomResponse> search(
            @Nullable UUID buildingId, @Nullable Integer minCapacity, @Nullable RoomType type) {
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
                request.type(), request.equipment());
        saveAndFlush(room, request);
        publish(RoomEventType.ROOM_CREATED, room);
        log.info("Room {} created in building {}", room.getId(), room.getBuildingId());
        return RoomResponse.from(room);
    }

    @Transactional
    public RoomResponse update(UUID id, RoomRequest request) {
        Room room = lockOrThrow(id);
        requireBuilding(request.buildingId());
        if (rooms.existsByBuildingIdAndNameAndIdNot(request.buildingId(), request.name(), id)) {
            throw duplicateName(request);
        }
        room.update(request.buildingId(), request.name(), request.capacity(), request.type(),
                request.equipment());
        saveAndFlush(room, request);
        publish(RoomEventType.ROOM_UPDATED, room);
        log.info("Room {} updated", id);
        return RoomResponse.from(room);
    }

    /** Hard delete; booking cancels the room's open bookings when it sees ROOM_DELETED (catalog.md#api). */
    @Transactional
    public void delete(UUID id) {
        Room room = lockOrThrow(id);
        rooms.delete(room);
        rooms.flush();
        publish(RoomEventType.ROOM_DELETED, room);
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

    /**
     * Writes the event in this transaction. Update and delete hold the room's row lock from loading until commit
     * ({@link #lockOrThrow}), so a concurrent change of the same room waits, sees the new state and gets a later
     * outbox row: per-room order holds even for a PUT that changes nothing (docs/events.md#producer-rules).
     */
    private void publish(RoomEventType type, Room room) {
        outbox.add(RoomEvent.TOPIC, room.getId().toString(), RoomEvent.of(type, room, clock.instant()));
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

    private Room lockOrThrow(UUID id) {
        return rooms.findByIdForUpdate(id).orElseThrow(() -> new NotFoundException("Room " + id + " does not exist"));
    }

    private Room getOrThrow(UUID id) {
        return rooms.findById(id).orElseThrow(() -> new NotFoundException("Room " + id + " does not exist"));
    }
}

package it.lap.roomflow.booking.room;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Booking's read-only copy of a Catalog room (spec business rule 2). Written only by
 * {@link RoomReplicaService} from {@code catalog.rooms}; deleted rooms stay with {@code deleted = true}.
 */
@Entity
@Table(name = "room_replica")
public class RoomReplica {

    @Id
    private UUID id;

    private UUID buildingId;

    private String name;

    private int capacity;

    @Enumerated(EnumType.STRING)
    private RoomType type;

    private boolean deleted;

    private Instant updatedAt;

    protected RoomReplica() {
    }

    RoomReplica(UUID id) {
        this.id = id;
    }

    /** Replaces the state with the event's snapshot: the last processed snapshot is the newest (consumer rule 5). */
    void apply(RoomEvent.Room snapshot, boolean deleted, Instant changedAt) {
        this.buildingId = snapshot.buildingId();
        this.name = snapshot.name();
        this.capacity = snapshot.capacity();
        this.type = snapshot.type();
        this.deleted = deleted;
        this.updatedAt = changedAt;
    }

    /**
     * Whether the stored snapshot must win over an event from {@code timestamp}: it is newer, or it is a deletion
     * from the same instant and the event is not one (a deletion is a room's final state; events with equal
     * timestamps have no order of their own). False for a row not written yet.
     */
    boolean supersedes(Instant timestamp, boolean deleteEvent) {
        if (updatedAt == null) {
            return false;
        }
        return updatedAt.isAfter(timestamp) || (deleted && !deleteEvent && updatedAt.equals(timestamp));
    }

    public UUID getId() {
        return id;
    }

    public UUID getBuildingId() {
        return buildingId;
    }

    public String getName() {
        return name;
    }

    public int getCapacity() {
        return capacity;
    }

    public RoomType getType() {
        return type;
    }

    public boolean isDeleted() {
        return deleted;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}

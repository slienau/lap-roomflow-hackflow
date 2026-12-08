package it.lap.roomflow.booking.room;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RoomReplicaRepository extends JpaRepository<RoomReplica, UUID> {

    /** Whether bookings may reference this room: it is in the replica and not deleted (400 {@code UNKNOWN_ROOM}). */
    boolean existsByIdAndDeletedFalse(UUID id);
}

package it.lap.roomflow.booking.room;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RoomReplicaRepository extends JpaRepository<RoomReplica, UUID> {
}

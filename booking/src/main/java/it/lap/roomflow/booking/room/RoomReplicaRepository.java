package it.lap.roomflow.booking.room;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public interface RoomReplicaRepository extends JpaRepository<RoomReplica, UUID> {

    /**
     * The room if bookings may reference it (it is in the replica and not deleted; otherwise 400
     * {@code UNKNOWN_ROOM}), with its row locked until the caller's transaction ends. Serialises every booking change
     * of one room, so two concurrent requests cannot both pass the overlap check (docs/services/booking.md#api,
     * Concurrency).
     *
     * <p>Lock order: this room row first, then booking rows. Every transaction that locks both, such as cancelling a
     * deleted room's bookings, must follow it, or two transactions can deadlock.
     *
     * <p>Runs only inside the caller's read-write transaction: outside one, the lock would end with the statement.
     * Native SQL because Hibernate turns a JPA {@code PESSIMISTIC_WRITE} lock into {@code FOR NO KEY UPDATE} on
     * PostgreSQL.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = "SELECT * FROM room_replica WHERE id = :id AND deleted = false FOR UPDATE", nativeQuery = true)
    Optional<RoomReplica> findBookableForUpdate(@Param("id") UUID id);
}

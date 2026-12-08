package it.lap.roomflow.booking.room;

import it.lap.roomflow.booking.kafka.ProcessedEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Keeps the room replica in step with {@code catalog.rooms} (docs/services/booking.md#events). */
@Service
class RoomReplicaService {

    private static final Logger log = LoggerFactory.getLogger(RoomReplicaService.class);

    private final RoomReplicaRepository rooms;
    private final ProcessedEvents processedEvents;

    RoomReplicaService(RoomReplicaRepository rooms, ProcessedEvents processedEvents) {
        this.rooms = rooms;
        this.processedEvents = processedEvents;
    }

    /**
     * Applies one room event exactly once. The dedup mark and the replica change commit together.
     * A {@code ROOM_DELETED} for a room never seen still creates the row, marked deleted.
     */
    @Transactional
    void apply(RoomEvent event) {
        event.requireValid();
        if (!processedEvents.markProcessed(event.eventId())) {
            log.info("Skipping duplicate eventId={} roomId={}", event.eventId(), event.room().id());
            return;
        }
        RoomEvent.Room snapshot = event.room();
        RoomReplica replica = rooms.findById(snapshot.id()).orElseGet(() -> new RoomReplica(snapshot.id()));
        replica.apply(snapshot, event.eventType() == RoomEventType.ROOM_DELETED, event.timestamp());
        rooms.save(replica);
        log.info("Applied {} eventId={} roomId={}", event.eventType(), event.eventId(), snapshot.id());
    }
}

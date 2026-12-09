package it.lap.roomflow.booking.room;

import it.lap.roomflow.booking.kafka.ProcessedEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Keeps the room replica in step with {@code catalog.rooms} (docs/services/booking.md#events). */
@Service
class RoomReplicaService {

    private static final Logger log = LoggerFactory.getLogger(RoomReplicaService.class);

    private final RoomReplicaRepository rooms;
    private final ProcessedEvents processedEvents;
    private final ApplicationEventPublisher applicationEvents;

    RoomReplicaService(RoomReplicaRepository rooms, ProcessedEvents processedEvents,
            ApplicationEventPublisher applicationEvents) {
        this.rooms = rooms;
        this.processedEvents = processedEvents;
        this.applicationEvents = applicationEvents;
    }

    /**
     * Applies one room event exactly once. The dedup mark and the replica change commit together.
     * A {@code ROOM_DELETED} for a room never seen still creates the row, marked deleted.
     *
     * <p>An event older than the stored snapshot, or one from the same instant as a stored deletion, only gets
     * marked processed. Per-room ordering normally rules
     * that out; it guards against a record replayed by hand from {@code catalog.rooms.DLT}, which would
     * otherwise roll the room back, e.g. make a deleted room bookable again.
     *
     * <p>An applied {@code ROOM_DELETED} publishes {@link RoomDeleted}, whose listener cancels the room's bookings in
     * this transaction. The replica change is flushed first, so the room row is locked before any booking row (lock
     * order room, then booking, docs/services/booking.md#api) and is not discarded when the cancelling update clears
     * the persistence context.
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
        boolean deleteEvent = event.eventType() == RoomEventType.ROOM_DELETED;
        if (replica.supersedes(event.timestamp(), deleteEvent)) {
            log.warn("Ignoring stale {} eventId={} roomId={}: timestamp {} is older than the stored {}",
                    event.eventType(), event.eventId(), snapshot.id(), event.timestamp(), replica.getUpdatedAt());
            return;
        }
        replica.apply(snapshot, deleteEvent, event.timestamp());
        if (!deleteEvent) {
            rooms.save(replica);
            log.info("Applied {} eventId={} roomId={}", event.eventType(), event.eventId(), snapshot.id());
            return;
        }
        rooms.saveAndFlush(replica);
        log.info("Applied {} eventId={} roomId={}", event.eventType(), event.eventId(), snapshot.id());
        applicationEvents.publishEvent(new RoomDeleted(snapshot.id(), event.timestamp()));
    }
}

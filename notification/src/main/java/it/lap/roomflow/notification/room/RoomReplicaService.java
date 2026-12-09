package it.lap.roomflow.notification.room;

import it.lap.roomflow.notification.kafka.ProcessedEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RoomReplicaService {

    private static final Logger log = LoggerFactory.getLogger(RoomReplicaService.class);

    private final ProcessedEventRepository processedEvents;
    private final RoomRepository rooms;

    public RoomReplicaService(ProcessedEventRepository processedEvents, RoomRepository rooms) {
        this.processedEvents = processedEvents;
        this.rooms = rooms;
    }

    @Transactional
    public void handle(RoomEvent event) {
        if (!processedEvents.markProcessed(event.eventId())) {
            log.info("Skipping duplicate room event eventId={}", event.eventId());
            return;
        }
        RoomEvent.RoomSnapshot room = event.room();
        if (event.eventType() == RoomEventType.ROOM_DELETED) {
            rooms.markDeleted(room.id(), room.name(), event.timestamp());
        } else {
            rooms.upsert(room.id(), room.name(), event.timestamp());
        }
        log.info("Applied {} for roomId={} eventId={}", event.eventType(), room.id(), event.eventId());
    }
}

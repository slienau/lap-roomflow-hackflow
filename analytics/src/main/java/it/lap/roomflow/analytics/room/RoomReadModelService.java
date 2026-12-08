package it.lap.roomflow.analytics.room;

import it.lap.roomflow.analytics.kafka.ProcessedEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RoomReadModelService {

    private static final Logger log = LoggerFactory.getLogger(RoomReadModelService.class);

    private final ProcessedEventRepository processedEvents;
    private final RoomRepository rooms;

    public RoomReadModelService(ProcessedEventRepository processedEvents, RoomRepository rooms) {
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
        boolean deleted = event.eventType() == RoomEventType.ROOM_DELETED;
        rooms.upsert(room.id(), room.buildingId(), room.name(), room.capacity(), deleted, event.timestamp());
        log.info("Applied {} for roomId={} eventId={}", event.eventType(), room.id(), event.eventId());
    }
}

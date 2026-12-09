package it.lap.roomflow.analytics.room;

import it.lap.roomflow.analytics.kafka.ProcessedEventRepository;
import it.lap.roomflow.analytics.stream.ChangeKind;
import it.lap.roomflow.analytics.stream.ReadModelChangedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RoomReadModelService {

    private static final Logger log = LoggerFactory.getLogger(RoomReadModelService.class);

    private final ProcessedEventRepository processedEvents;
    private final RoomRepository rooms;
    private final ApplicationEventPublisher eventPublisher;

    public RoomReadModelService(
            ProcessedEventRepository processedEvents,
            RoomRepository rooms,
            ApplicationEventPublisher eventPublisher) {
        this.processedEvents = processedEvents;
        this.rooms = rooms;
        this.eventPublisher = eventPublisher;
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
        eventPublisher.publishEvent(new ReadModelChangedEvent(ChangeKind.ROOMS));
        log.info("Applied {} for roomId={} eventId={}", event.eventType(), room.id(), event.eventId());
    }
}

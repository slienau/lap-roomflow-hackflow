package it.lap.roomflow.analytics.occupancy;

import it.lap.roomflow.analytics.kafka.ProcessedEventRepository;
import it.lap.roomflow.analytics.stream.ChangeKind;
import it.lap.roomflow.analytics.stream.ReadModelChangedEvent;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OccupancyReadModelService {

    private static final Logger log = LoggerFactory.getLogger(OccupancyReadModelService.class);

    private final ProcessedEventRepository processedEvents;
    private final OccupancyRepository occupancies;
    private final ApplicationEventPublisher eventPublisher;
    private final int occupiedSecondsPerReading;

    public OccupancyReadModelService(ProcessedEventRepository processedEvents,
                                     OccupancyRepository occupancies,
                                     ApplicationEventPublisher eventPublisher,
                                     @Value("${roomflow.analytics.simulator-interval}") Duration simulatorInterval) {
        this.processedEvents = processedEvents;
        this.occupancies = occupancies;
        this.eventPublisher = eventPublisher;
        this.occupiedSecondsPerReading = Math.toIntExact(simulatorInterval.toSeconds());
    }

    @Transactional
    public void handle(SensorReadingEvent event) {
        if (!processedEvents.markProcessed(event.eventId())) {
            log.info("Skipping duplicate sensor reading eventId={}", event.eventId());
            return;
        }
        occupancies.upsertCurrentOccupancy(event.roomId(), event.peopleCount(), event.timestamp());
        if (event.peopleCount() >= 1) {
            occupancies.insertOccupiedReading(
                    event.eventId(), event.roomId(), event.timestamp(), occupiedSecondsPerReading);
        }
        eventPublisher.publishEvent(new ReadModelChangedEvent(ChangeKind.OCCUPANCY));
        log.debug("Applied sensor reading roomId={} peopleCount={} eventId={}",
                event.roomId(), event.peopleCount(), event.eventId());
    }
}

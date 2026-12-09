package it.lap.roomflow.booking.reading;

import it.lap.roomflow.booking.booking.BookingCheckIns;
import it.lap.roomflow.booking.kafka.ProcessedEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Applies sensor readings: the room's latest reading, and check-in (docs/services/booking.md#events). */
@Service
class SensorReadingService {

    private static final Logger log = LoggerFactory.getLogger(SensorReadingService.class);

    private final ProcessedEvents processedEvents;
    private final RoomLastReadings lastReadings;
    private final BookingCheckIns checkIns;

    SensorReadingService(ProcessedEvents processedEvents, RoomLastReadings lastReadings, BookingCheckIns checkIns) {
        this.processedEvents = processedEvents;
        this.lastReadings = lastReadings;
        this.checkIns = checkIns;
    }

    /**
     * Applies one reading exactly once. The dedup mark, the latest reading and a check-in with its outbox row commit
     * together. Readings of rooms that are not in the replica are recorded too (docs/events.md, consumer rule 6).
     */
    @Transactional
    void apply(SensorReading reading) {
        reading.requireValid();
        if (!processedEvents.markProcessed(reading.eventId())) {
            log.info("Skipping duplicate eventId={} roomId={}", reading.eventId(), reading.roomId());
            return;
        }
        lastReadings.record(reading.roomId(), reading.timestamp());
        if (reading.peopleCount() >= 1) {
            checkIns.checkIn(reading.roomId(), reading.timestamp());
        }
    }
}

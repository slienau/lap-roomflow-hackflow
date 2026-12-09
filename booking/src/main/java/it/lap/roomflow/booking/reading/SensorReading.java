package it.lap.roomflow.booking.reading;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import it.lap.roomflow.booking.kafka.InvalidEventException;
import java.time.Instant;
import java.util.UUID;

/**
 * An event on {@code sensors.occupancy} (docs/events.md#event-bodies). An unknown {@code eventType} fails JSON
 * parsing, so it is dead-lettered without retry like any other unparseable record.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record SensorReading(UUID eventId, SensorEventType eventType, Instant timestamp, UUID roomId, Integer peopleCount) {

    /** Throws {@link InvalidEventException} if a field the contract requires is missing or invalid. */
    void requireValid() {
        if (eventId == null || eventType == null || timestamp == null || roomId == null || peopleCount == null) {
            throw invalid("missing eventId, eventType, timestamp, roomId or peopleCount");
        }
        if (peopleCount < 0) {
            throw invalid("peopleCount must not be negative");
        }
    }

    private InvalidEventException invalid(String reason) {
        return new InvalidEventException("Sensor reading " + eventId + " breaks the contract: " + reason);
    }
}

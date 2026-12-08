package it.lap.roomflow.analytics.occupancy;

import it.lap.roomflow.analytics.kafka.InvalidEventException;
import java.time.Instant;
import java.util.UUID;

public record SensorReadingEvent(
        UUID eventId,
        String eventType,
        Instant timestamp,
        UUID roomId,
        Integer peopleCount) {

    public void validate() {
        if (eventId == null || !"SENSOR_READING".equals(eventType) || timestamp == null
                || roomId == null || peopleCount == null || peopleCount < 0) {
            throw new InvalidEventException("Sensor reading event " + eventId + " has missing or invalid fields");
        }
    }
}

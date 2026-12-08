package it.lap.roomflow.simulator.reading;

import java.time.Instant;
import java.util.UUID;

/** A {@code SENSOR_READING} event on {@code sensors.occupancy} (docs/events.md). */
record SensorReading(UUID eventId, String eventType, Instant timestamp, UUID roomId, int peopleCount) {

    static SensorReading of(UUID roomId, int peopleCount, Instant now) {
        return new SensorReading(UUID.randomUUID(), "SENSOR_READING", now, roomId, peopleCount);
    }
}

package it.lap.roomflow.simulator.state;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.UUID;

/** An event on {@code catalog.rooms}; only the fields the simulator uses (docs/events.md). */
@JsonIgnoreProperties(ignoreUnknown = true)
record RoomEvent(UUID eventId, RoomEventType eventType, Instant timestamp, Payload room) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Payload(UUID id, Integer capacity) {
    }
}

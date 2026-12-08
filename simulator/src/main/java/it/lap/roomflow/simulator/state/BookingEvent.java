package it.lap.roomflow.simulator.state;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.UUID;

/** An event on {@code bookings.events}; only the fields the simulator uses (docs/events.md). */
@JsonIgnoreProperties(ignoreUnknown = true)
record BookingEvent(UUID eventId, BookingEventType eventType, Instant timestamp, Payload booking) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Payload(UUID id, UUID roomId, Instant start, Instant end, Integer expectedAttendees,
                   BookingStatus status, String title) {
    }
}

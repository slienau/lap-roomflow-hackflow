package it.lap.roomflow.simulator.state;

import java.time.Instant;
import java.util.UUID;

/** What the simulator needs to know about a booking to produce plausible readings for its room. */
public record Booking(UUID id, UUID roomId, Instant start, Instant end, int expectedAttendees,
                      BookingStatus status, String title) {
}

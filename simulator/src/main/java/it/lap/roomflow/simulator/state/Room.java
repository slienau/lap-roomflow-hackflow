package it.lap.roomflow.simulator.state;

import java.util.UUID;

/** What the simulator needs to know about a room: its capacity and whether it still exists. */
public record Room(UUID id, int capacity, boolean deleted) {
}

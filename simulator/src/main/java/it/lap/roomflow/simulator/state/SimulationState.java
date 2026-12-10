package it.lap.roomflow.simulator.state;

import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The simulator's in-memory view of rooms and bookings, rebuilt from the topics on every start
 * (docs/services/simulator.md#state, ADR 0006).
 *
 * <p>Every event carries a full snapshot, so applying one simply replaces the stored entity.
 * Applying the same event twice gives the same state, which is why the simulator needs no
 * {@code processed_event} table (docs/events.md#consumer-rules, rule 1).
 * Written by the Kafka listener thread, read by the publishing scheduler, hence concurrent maps.
 */
@Service
public class SimulationState {

    private final Map<UUID, Room> rooms = new ConcurrentHashMap<>();
    private final Map<UUID, Booking> bookings = new ConcurrentHashMap<>();
    private final Set<UUID> seededHistory = ConcurrentHashMap.newKeySet();

    /** Title marker of the seeded demo history (docs/services/booking.md#demo-history), at the end of the title. */
    static final String HISTORY_MARK = " [history]";
    /**
     * A booking event published this long after its own {@code timestamp} was written by the demo-history seed, which
     * publishes days of history at once; a live event leaves booking's outbox within a second.
     */
    static final Duration SEEDED_LATENESS = Duration.ofHours(1); // config-check: ok how the seed is recognised

    void apply(RoomEvent event) {
        RoomEvent.Payload room = event.room();
        // An unknown eventType already fails in Jackson (not retried); a missing one is null here.
        if (event.eventType() == null) {
            throw new InvalidEventException("Room event " + event.eventId() + " has no eventType");
        }
        if (room == null || room.id() == null || room.capacity() == null || room.capacity() < 1) {
            throw new InvalidEventException("Room event " + event.eventId() + " has no room id or valid capacity");
        }
        boolean deleted = event.eventType() == RoomEventType.ROOM_DELETED;
        rooms.put(room.id(), new Room(room.id(), room.capacity(), deleted));
    }

    void apply(BookingEvent event) {
        apply(event, event.timestamp());
    }

    /** {@code publishedAt}: when the event was put on the topic (the Kafka record's timestamp). */
    void apply(BookingEvent event, Instant publishedAt) {
        BookingEvent.Payload b = event.booking();
        if (event.eventType() == null) {
            throw new InvalidEventException("Booking event " + event.eventId() + " has no eventType");
        }
        if (b == null || b.id() == null || b.roomId() == null || b.start() == null || b.end() == null
                || !b.start().isBefore(b.end()) || b.expectedAttendees() == null || b.expectedAttendees() < 1
                || b.status() == null) {
            throw new InvalidEventException("Booking event " + event.eventId() + " lacks valid booking fields");
        }
        // A booking may arrive before its room (no order across topics, consumer rule 6): store it anyway.
        bookings.put(b.id(), new Booking(b.id(), b.roomId(), b.start(), b.end(), b.expectedAttendees(),
                b.status(), b.title() == null ? "" : b.title()));
        if (b.status() == BookingStatus.CHECKED_IN && b.title() != null && b.title().endsWith(HISTORY_MARK)
                && event.timestamp() != null && !publishedAt.isBefore(event.timestamp().plus(SEEDED_LATENESS))) {
            seededHistory.add(b.id());
        }
    }

    /**
     * Whether the booking is part of the seeded demo history: its title ends with the marker and it was checked in by
     * an event the seed published long after it happened. A live booking a user titled "... [history]" is not.
     */
    public boolean isSeededHistory(UUID bookingId) {
        return seededHistory.contains(bookingId);
    }

    /** Rooms that exist now, i.e. the rooms that get a reading every tick. */
    public List<Room> activeRooms() {
        return rooms.values().stream().filter(room -> !room.deleted()).toList();
    }

    public Optional<Room> room(UUID roomId) {
        return Optional.ofNullable(rooms.get(roomId));
    }

    public Optional<Booking> booking(UUID bookingId) {
        return Optional.ofNullable(bookings.get(bookingId));
    }

    /** Every booking in any status. */
    public Collection<Booking> bookings() {
        return List.copyOf(bookings.values());
    }

    public List<Booking> bookingsOf(UUID roomId) {
        return bookings.values().stream().filter(booking -> booking.roomId().equals(roomId)).toList();
    }
}

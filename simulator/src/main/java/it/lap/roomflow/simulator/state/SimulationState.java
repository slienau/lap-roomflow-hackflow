package it.lap.roomflow.simulator.state;

import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

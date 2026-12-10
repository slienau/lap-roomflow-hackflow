package it.lap.roomflow.simulator.state;

import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Applies the shared contract examples (contracts/events) to the in-memory state. */
class SimulationStateTests {

    private static final UUID ROOM_ID = UUID.fromString("00000000-0000-4000-a000-000000000101");
    private static final UUID BOOKING_ID = UUID.fromString("7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d");

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final SimulationState state = new SimulationState();

    @Test
    void storesCreatedRoomWithCapacity() {
        state.apply(roomEvent("room-created.json"));

        assertThat(state.activeRooms()).containsExactly(new Room(ROOM_ID, 120, false));
    }

    @Test
    void appliesLatestRoomSnapshot() {
        state.apply(roomEvent("room-created.json"));
        state.apply(roomEvent("room-updated.json"));

        assertThat(state.room(ROOM_ID)).contains(new Room(ROOM_ID, 100, false));
    }

    @Test
    void deletedRoomIsNoLongerActive() {
        state.apply(roomEvent("room-created.json"));
        state.apply(roomEvent("room-deleted.json"));

        assertThat(state.activeRooms()).isEmpty();
        assertThat(state.room(ROOM_ID)).hasValueSatisfying(room -> assertThat(room.deleted()).isTrue());
    }

    @Test
    void sameEventTwiceGivesSameState() {
        state.apply(roomEvent("room-created.json"));
        state.apply(roomEvent("room-created.json"));
        state.apply(bookingEvent("booking-created.json"));
        state.apply(bookingEvent("booking-created.json"));

        assertThat(state.activeRooms()).hasSize(1);
        assertThat(state.bookingsOf(ROOM_ID)).hasSize(1);
    }

    @Test
    void storesBookingFields() {
        state.apply(bookingEvent("booking-created.json"));

        assertThat(state.booking(BOOKING_ID)).contains(new Booking(BOOKING_ID, ROOM_ID,
                Instant.parse("2026-12-09T10:00:00Z"), Instant.parse("2026-12-09T11:30:00Z"), 80,
                BookingStatus.CONFIRMED, "Distributed Systems Lecture"));
    }

    @Test
    void storesBookingBeforeItsRoomIsKnown() {
        state.apply(bookingEvent("booking-created.json"));

        assertThat(state.room(ROOM_ID)).isEmpty();
        assertThat(state.bookingsOf(ROOM_ID)).hasSize(1);
    }

    @Test
    void followsBookingThroughEveryStatus() {
        state.apply(bookingEvent("booking-created.json"));
        state.apply(bookingEvent("booking-updated.json"));
        assertThat(status()).isEqualTo(BookingStatus.CONFIRMED);

        state.apply(bookingEvent("booking-checked-in.json"));
        assertThat(status()).isEqualTo(BookingStatus.CHECKED_IN);

        state.apply(bookingEvent("booking-no-show.json"));
        assertThat(status()).isEqualTo(BookingStatus.NO_SHOW);

        state.apply(bookingEvent("booking-cancelled.json"));
        assertThat(status()).isEqualTo(BookingStatus.CANCELLED);
    }

    @Test
    void rejectsRoomEventWithoutRoom() {
        RoomEvent event = jsonMapper.readValue("""
                {"eventId":"3f6c1e2a-8b1d-4c39-9a51-0c2f7d1e5a09","eventType":"ROOM_CREATED",
                 "timestamp":"2026-12-09T08:00:00Z"}""", RoomEvent.class);

        assertThatThrownBy(() -> state.apply(event)).isInstanceOf(InvalidEventException.class);
    }

    @Test
    void unknownEventTypeFailsDeserialization() {
        // A JacksonException is not retried, so the event goes straight to the DLT (KafkaErrorHandlingConfig).
        assertThatThrownBy(() -> jsonMapper.readValue(contract("room-created.json")
                .replace("ROOM_CREATED", "ROOM_DELETE"), RoomEvent.class)).isInstanceOf(JacksonException.class);
        assertThatThrownBy(() -> jsonMapper.readValue(contract("booking-created.json")
                .replace("BOOKING_CREATED", "BOOKING_MOVED"), BookingEvent.class)).isInstanceOf(JacksonException.class);
    }

    @Test
    void rejectsEventWithoutEventType() {
        RoomEvent room = jsonMapper.readValue(contract("room-created.json")
                .replace("\"eventType\": \"ROOM_CREATED\",", ""), RoomEvent.class);
        BookingEvent booking = jsonMapper.readValue(contract("booking-created.json")
                .replace("\"eventType\": \"BOOKING_CREATED\",", ""), BookingEvent.class);

        assertThat(room.eventType()).isNull();
        assertThat(booking.eventType()).isNull();
        assertThatThrownBy(() -> state.apply(room)).isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> state.apply(booking)).isInstanceOf(InvalidEventException.class);
    }

    @Test
    void rejectsValuesOutsideTheContract() {
        RoomEvent zeroCapacity = jsonMapper.readValue(contract("room-created.json")
                .replace("\"capacity\": 120", "\"capacity\": 0"), RoomEvent.class);
        BookingEvent endBeforeStart = jsonMapper.readValue(contract("booking-created.json")
                .replace("2026-12-09T11:30:00Z", "2026-12-09T09:00:00Z"), BookingEvent.class);

        assertThatThrownBy(() -> state.apply(zeroCapacity)).isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> state.apply(endBeforeStart)).isInstanceOf(InvalidEventException.class);
    }

    private BookingStatus status() {
        return state.booking(BOOKING_ID).orElseThrow().status();
    }

    private RoomEvent roomEvent(String file) {
        return jsonMapper.readValue(contract(file), RoomEvent.class);
    }

    @Test
    void recognisesTheSeededHistoryByItsLatePublication() {
        // booking-checked-in.json: CHECKED_IN, timestamp 2026-12-09T10:02:30Z.
        BookingEvent seeded = jsonMapper.readValue(contract("booking-checked-in.json")
                .replace("Distributed Systems Lecture", "Study Group [history]"), BookingEvent.class);
        Instant happened = seeded.timestamp();

        state.apply(seeded, happened.plusSeconds(1));
        assertThat(state.isSeededHistory(BOOKING_ID)).as("live, published at once").isFalse();

        state.apply(seeded, happened.plus(Duration.ofDays(1)));
        assertThat(state.isSeededHistory(BOOKING_ID)).as("published by the seed a day later").isTrue();
    }

    private BookingEvent bookingEvent(String file) {
        return jsonMapper.readValue(contract(file), BookingEvent.class);
    }

    static String contract(String file) {
        try {
            return Files.readString(Path.of("../contracts/events", file));
        } catch (IOException e) {
            throw new IllegalStateException("Contract example " + file + " not found", e);
        }
    }
}

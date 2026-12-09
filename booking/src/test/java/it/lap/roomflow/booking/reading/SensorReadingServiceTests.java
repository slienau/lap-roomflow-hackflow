package it.lap.roomflow.booking.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import it.lap.roomflow.booking.TestcontainersConfiguration;
import it.lap.roomflow.booking.kafka.InvalidEventException;
import it.lap.roomflow.booking.room.ContractExamples;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Check-in and the latest reading per room against a real PostgreSQL (docs/services/booking.md#events,
 * #check-in-and-no-show). {@code CHECKIN_WINDOW} is the default {@code PT15M}. Every test uses its own room, except
 * the contract tests, which use the room of the contract examples.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class SensorReadingServiceTests {

    private static final Duration WINDOW = Duration.ofMinutes(15);

    /** Room, booking and times of contracts/events/sensor-reading.json and booking-checked-in.json. */
    private static final UUID CONTRACT_ROOM = UUID.fromString("00000000-0000-4000-a000-000000000101");
    private static final UUID CONTRACT_BOOKING = UUID.fromString("7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d");
    private static final Instant START = Instant.parse("2026-12-09T10:00:00Z");

    @Autowired
    private SensorReadingService service;

    @Autowired
    private RoomLastReadings lastReadings;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void removeContractRoomData() {
        jdbc.sql("DELETE FROM booking WHERE room_id = ?").param(CONTRACT_ROOM).update();
        jdbc.sql("DELETE FROM outbox WHERE event_key = ?").param(CONTRACT_ROOM.toString()).update();
        jdbc.sql("DELETE FROM room_last_reading WHERE room_id = ?").param(CONTRACT_ROOM).update();
        jdbc.sql("DELETE FROM processed_event").update();
    }

    @Test
    void contractReadingChecksInContractBooking() {
        booking(CONTRACT_BOOKING, CONTRACT_ROOM, START, START.plus(Duration.ofMinutes(90)), "CONFIRMED");

        service.apply(parse(ContractExamples.read("sensor-reading.json")));

        assertThat(status(CONTRACT_BOOKING)).isEqualTo("CHECKED_IN");
        List<String> events = outboxPayloads(CONTRACT_ROOM);
        assertThat(events).hasSize(1);
        String event = events.getFirst();
        assertThat((String) JsonPath.read(event, "$.eventType")).isEqualTo("BOOKING_CHECKED_IN");
        assertThat((String) JsonPath.read(event, "$.booking.id")).isEqualTo(CONTRACT_BOOKING.toString());
        assertThat((String) JsonPath.read(event, "$.booking.status")).isEqualTo("CHECKED_IN");
        assertThat(lastReadings.latest(CONTRACT_ROOM)).contains(Instant.parse("2026-12-09T10:02:30Z"));
    }

    @Test
    void replayingTheSameReadingChangesNothing() {
        booking(CONTRACT_BOOKING, CONTRACT_ROOM, START, START.plus(Duration.ofMinutes(90)), "CONFIRMED");
        String reading = ContractExamples.read("sensor-reading.json");
        service.apply(parse(reading));
        Instant updatedAt = updatedAt(CONTRACT_BOOKING);

        service.apply(parse(reading));

        assertThat(status(CONTRACT_BOOKING)).isEqualTo("CHECKED_IN");
        assertThat(updatedAt(CONTRACT_BOOKING)).isEqualTo(updatedAt);
        assertThat(outboxPayloads(CONTRACT_ROOM)).hasSize(1);
        assertThat(jdbc.sql("SELECT count(*) FROM processed_event").query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void replayedEventIdIsSkippedEvenIfItsContentWouldChangeState() {
        booking(CONTRACT_BOOKING, CONTRACT_ROOM, START, START.plus(Duration.ofMinutes(90)), "CONFIRMED");
        String empty = ContractExamples.read("sensor-reading.json")
                .replace("\"peopleCount\": 74", "\"peopleCount\": 0");
        service.apply(parse(empty));

        // Same eventId, now with people and a later timestamp: processed again, it would check in and move the reading.
        service.apply(parse(ContractExamples.read("sensor-reading.json")
                .replace("2026-12-09T10:02:30Z", "2026-12-09T10:03:00Z")));

        assertThat(status(CONTRACT_BOOKING)).isEqualTo("CONFIRMED");
        assertThat(outboxPayloads(CONTRACT_ROOM)).isEmpty();
        assertThat(lastReadings.latest(CONTRACT_ROOM)).contains(Instant.parse("2026-12-09T10:02:30Z"));
    }

    @Test
    void readingBeforeStartNeverChecksIn() {
        UUID room = UUID.randomUUID();
        UUID id = booking(room, START, START.plus(Duration.ofHours(1)), "CONFIRMED");

        apply(room, START.minusSeconds(1), 30);

        assertThat(status(id)).isEqualTo("CONFIRMED");
        assertThat(outboxPayloads(room)).isEmpty();
    }

    @Test
    void readingAtStartChecksIn() {
        UUID room = UUID.randomUUID();
        UUID id = booking(room, START, START.plus(Duration.ofHours(1)), "CONFIRMED");

        apply(room, START, 1);

        assertThat(status(id)).isEqualTo("CHECKED_IN");
    }

    @Test
    void windowEndsCheckInWindowAfterStart() {
        UUID lastMoment = UUID.randomUUID();
        UUID lastId = booking(lastMoment, START, START.plus(Duration.ofHours(1)), "CONFIRMED");
        UUID tooLate = UUID.randomUUID();
        UUID lateId = booking(tooLate, START, START.plus(Duration.ofHours(1)), "CONFIRMED");

        apply(lastMoment, START.plus(WINDOW).minusSeconds(1), 5);
        apply(tooLate, START.plus(WINDOW), 5);

        assertThat(status(lastId)).isEqualTo("CHECKED_IN");
        assertThat(status(lateId)).isEqualTo("CONFIRMED");
    }

    @Test
    void windowNeverExtendsPastEndSoBackToBackBookingGetsTheReading() {
        UUID room = UUID.randomUUID();
        Instant change = START.plus(Duration.ofMinutes(5));
        UUID first = booking(room, START, change, "CONFIRMED");
        UUID second = booking(room, change, START.plus(Duration.ofHours(1)), "CONFIRMED");

        apply(room, change, 20);

        assertThat(status(first)).isEqualTo("CONFIRMED");
        assertThat(status(second)).isEqualTo("CHECKED_IN");
    }

    @Test
    void emptyRoomChecksNothingInButCountsAsLatestReading() {
        UUID room = UUID.randomUUID();
        UUID id = booking(room, START, START.plus(Duration.ofHours(1)), "CONFIRMED");

        apply(room, START.plusSeconds(30), 0);

        assertThat(status(id)).isEqualTo("CONFIRMED");
        assertThat(lastReadings.latest(room)).contains(START.plusSeconds(30));
    }

    @Test
    void onlyConfirmedBookingsAreCheckedIn() {
        UUID cancelledRoom = UUID.randomUUID();
        UUID cancelled = booking(cancelledRoom, START, START.plus(Duration.ofHours(1)), "CANCELLED");
        UUID noShowRoom = UUID.randomUUID();
        UUID noShow = booking(noShowRoom, START, START.plus(Duration.ofHours(1)), "NO_SHOW");

        apply(cancelledRoom, START.plusSeconds(30), 10);
        apply(noShowRoom, START.plusSeconds(30), 10);

        assertThat(status(cancelled)).isEqualTo("CANCELLED");
        assertThat(status(noShow)).isEqualTo("NO_SHOW");
        assertThat(outboxPayloads(cancelledRoom)).isEmpty();
        assertThat(outboxPayloads(noShowRoom)).isEmpty();
    }

    @Test
    void laterReadingsInTheWindowPublishNoSecondCheckIn() {
        UUID room = UUID.randomUUID();
        UUID id = booking(room, START, START.plus(Duration.ofHours(1)), "CONFIRMED");

        apply(room, START.plusSeconds(5), 10);
        apply(room, START.plusSeconds(10), 12);

        assertThat(status(id)).isEqualTo("CHECKED_IN");
        assertThat(outboxPayloads(room)).hasSize(1);
    }

    @Test
    void latestReadingNeverMovesBackAndIsKeptForUnknownRooms() {
        UUID unknownRoom = UUID.randomUUID();

        apply(unknownRoom, START.plusSeconds(60), 3);
        apply(unknownRoom, START, 3);

        assertThat(lastReadings.latest(unknownRoom)).contains(START.plusSeconds(60));
    }

    @Test
    void rejectsReadingThatBreaksTheContractAndRecordsNothing() {
        UUID room = UUID.randomUUID();

        assertThatThrownBy(() -> service.apply(parse(reading(room, START, -1))))
                .isInstanceOf(InvalidEventException.class);

        assertThat(lastReadings.latest(room)).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM processed_event").query(Long.class).single()).isZero();
    }

    static String reading(UUID roomId, Instant at, int peopleCount) {
        return """
                {"eventId": "%s", "eventType": "SENSOR_READING", "timestamp": "%s", "roomId": "%s", "peopleCount": %d}
                """.formatted(UUID.randomUUID(), at, roomId, peopleCount);
    }

    private void apply(UUID roomId, Instant at, int peopleCount) {
        service.apply(parse(reading(roomId, at, peopleCount)));
    }

    private SensorReading parse(String json) {
        return jsonMapper.readValue(json, SensorReading.class);
    }

    private UUID booking(UUID roomId, Instant start, Instant end, String status) {
        return booking(UUID.randomUUID(), roomId, start, end, status);
    }

    private UUID booking(UUID id, UUID roomId, Instant start, Instant end, String status) {
        Timestamp created = Timestamp.from(START.minus(Duration.ofDays(1)));
        jdbc.sql("""
                INSERT INTO booking (id, room_id, organizer, title, start_at, end_at, expected_attendees, status,
                                     created_at, updated_at)
                VALUES (?, ?, 'ada.lovelace@campus.example', 'Distributed Systems Lecture', ?, ?, 90, ?, ?, ?)
                """).params(id, roomId, Timestamp.from(start), Timestamp.from(end), status, created, created)
                .update();
        return id;
    }

    private String status(UUID id) {
        return jdbc.sql("SELECT status FROM booking WHERE id = ?").param(id).query(String.class).single();
    }

    private Instant updatedAt(UUID id) {
        return jdbc.sql("SELECT updated_at FROM booking WHERE id = ?").param(id).query(Timestamp.class).single()
                .toInstant();
    }

    private List<String> outboxPayloads(UUID roomId) {
        return jdbc.sql("SELECT payload FROM outbox WHERE event_key = ? ORDER BY id").param(roomId.toString())
                .query(String.class).list();
    }
}

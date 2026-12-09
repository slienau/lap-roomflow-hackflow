package it.lap.roomflow.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import it.lap.roomflow.booking.room.ContractExamples;
import it.lap.roomflow.booking.room.RoomEvents;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * {@code ROOM_DELETED} cancels the room's {@code CONFIRMED} bookings that end after the event's timestamp, with one
 * {@code BOOKING_CANCELLED} ({@code reason = ROOM_DELETED}) each, and leaves every other booking alone
 * (docs/services/booking.md#events). Bookings are inserted directly, so they can lie in the past and have any status.
 * Every test uses its own room.
 */
class RoomDeletionTests extends BookingApiTestSupport {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    /** The {@code ROOM_DELETED} timestamp: a little before the service's clock, as for a consumer that lags. */
    private static final Instant DELETED_AT = NOW.minus(Duration.ofMinutes(5));

    /** Creation and last change of the inserted bookings, well before the deletion. */
    private static final Instant CREATED_AT = NOW.minus(Duration.ofDays(1));

    @Autowired
    private RoomEvents roomEvents;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Test
    void cancelsUpcomingAndOngoingConfirmedBookings() {
        UUID roomId = createdRoom();
        UUID upcoming = booking(roomId, NOW.plus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(2)), "CONFIRMED");
        UUID ongoing = booking(roomId, DELETED_AT.minus(Duration.ofMinutes(30)), DELETED_AT.plus(Duration.ofMinutes(30)),
                "CONFIRMED");

        roomEvents.apply(roomDeleted(roomId, DELETED_AT));

        assertThat(status(upcoming)).isEqualTo("CANCELLED");
        assertThat(status(ongoing)).isEqualTo("CANCELLED");
        // Processing time, not the deletion's time: the event timestamp is the booking's updated_at.
        assertThat(updatedAt(upcoming)).isEqualTo(NOW);
        List<String> events = outboxPayloads(roomId);
        // Ordered by start: the ongoing booking first.
        assertThat(events).extracting(event -> (String) JsonPath.read(event, "$.booking.id"))
                .containsExactly(ongoing.toString(), upcoming.toString());
        assertThat(events).allSatisfy(event -> {
            assertThat((String) JsonPath.read(event, "$.eventType")).isEqualTo("BOOKING_CANCELLED");
            assertThat((String) JsonPath.read(event, "$.reason")).isEqualTo("ROOM_DELETED");
            assertThat((String) JsonPath.read(event, "$.booking.status")).isEqualTo("CANCELLED");
            assertThat((String) JsonPath.read(event, "$.booking.roomId")).isEqualTo(roomId.toString());
            assertThat((String) JsonPath.read(event, "$.timestamp")).isEqualTo(NOW.toString());
        });
        assertThat(outboxEventTypes(roomId)).containsExactly("BOOKING_CANCELLED", "BOOKING_CANCELLED");
    }

    @Test
    void leavesOtherBookingsAlone() {
        UUID roomId = createdRoom();
        UUID checkedIn = booking(roomId, DELETED_AT.minus(Duration.ofMinutes(10)), NOW.plus(Duration.ofHours(1)),
                "CHECKED_IN");
        UUID ended = booking(roomId, DELETED_AT.minus(Duration.ofHours(3)), DELETED_AT.minus(Duration.ofHours(2)),
                "CONFIRMED");
        UUID endsAtDeletion = booking(roomId, DELETED_AT.minus(Duration.ofHours(1)), DELETED_AT, "CONFIRMED");
        UUID cancelled = booking(roomId, NOW.plus(Duration.ofHours(3)), NOW.plus(Duration.ofHours(4)), "CANCELLED");
        UUID noShow = booking(roomId, DELETED_AT.minus(Duration.ofMinutes(40)), DELETED_AT.plus(Duration.ofMinutes(20)),
                "NO_SHOW");
        UUID otherRoom = createdRoom();
        UUID ofOtherRoom = booking(otherRoom, NOW.plus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(2)),
                "CONFIRMED");

        roomEvents.apply(roomDeleted(roomId, DELETED_AT));

        assertThat(status(checkedIn)).isEqualTo("CHECKED_IN");
        assertThat(status(ended)).isEqualTo("CONFIRMED");
        assertThat(status(endsAtDeletion)).isEqualTo("CONFIRMED");
        assertThat(status(cancelled)).isEqualTo("CANCELLED");
        assertThat(status(noShow)).isEqualTo("NO_SHOW");
        assertThat(status(ofOtherRoom)).isEqualTo("CONFIRMED");
        for (UUID untouched : List.of(checkedIn, ended, endsAtDeletion, cancelled, noShow, ofOtherRoom)) {
            assertThat(updatedAt(untouched)).isEqualTo(CREATED_AT);
        }
        assertThat(outboxPayloads(roomId)).isEmpty();
        assertThat(outboxPayloads(otherRoom)).isEmpty();
    }

    @Test
    void marksRoomDeletedSoItCannotBeBookedAnyMore() {
        UUID roomId = createdRoom();

        roomEvents.apply(roomDeleted(roomId, DELETED_AT));

        assertThat(jdbc.sql("SELECT deleted FROM room_replica WHERE id = ?").param(roomId).query(Boolean.class)
                .single()).isTrue();
        MvcTestResult result = post(body(roomId, at(9), at(10), 5));
        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("UNKNOWN_ROOM");
    }

    @Test
    void cancelsNothingForRoomItNeverSaw() {
        UUID roomId = UUID.randomUUID();

        roomEvents.apply(roomDeleted(roomId, DELETED_AT));

        assertThat(jdbc.sql("SELECT deleted FROM room_replica WHERE id = ?").param(roomId).query(Boolean.class)
                .single()).isTrue();
        assertThat(outboxPayloads(roomId)).isEmpty();
    }

    @Test
    void sameDeletionTwiceCancelsOnce() {
        UUID roomId = createdRoom();
        UUID upcoming = booking(roomId, NOW.plus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(2)), "CONFIRMED");
        String deletion = roomDeleted(roomId, DELETED_AT);

        roomEvents.apply(deletion);
        roomEvents.apply(deletion);

        assertThat(status(upcoming)).isEqualTo("CANCELLED");
        assertThat(outboxPayloads(roomId)).hasSize(1);
    }

    @Test
    void staleDeletionCancelsNothing() {
        UUID roomId = createdRoom();
        // A newer snapshot is stored; the deletion is older, e.g. replayed by hand from catalog.rooms.DLT.
        roomEvents.apply(withTimestamp(ContractExamples.readWithFreshIds("room-updated.json", roomId), NOW));
        UUID upcoming = booking(roomId, NOW.plus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(2)), "CONFIRMED");

        roomEvents.apply(roomDeleted(roomId, DELETED_AT));

        assertThat(status(upcoming)).isEqualTo("CONFIRMED");
        assertThat(outboxPayloads(roomId)).isEmpty();
        assertThat(jdbc.sql("SELECT deleted FROM room_replica WHERE id = ?").param(roomId).query(Boolean.class)
                .single()).isFalse();
    }

    @Test
    void cancelsBookingsOfRoomDeletedOnTopic() throws Exception {
        UUID roomId = createdRoom();
        UUID upcoming = booking(roomId, NOW.plus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(2)), "CONFIRMED");

        kafkaTemplate.send("catalog.rooms", roomId.toString(), roomDeleted(roomId, DELETED_AT)).get();

        await().atMost(TIMEOUT).until(() -> "CANCELLED".equals(status(upcoming)));
        assertThat(outboxPayloads(roomId)).singleElement()
                .satisfies(event -> assertThat((String) JsonPath.read(event, "$.reason")).isEqualTo("ROOM_DELETED"));
    }

    /** A room in the replica, created through {@code catalog.rooms} a day before the clock. */
    private UUID createdRoom() {
        UUID roomId = UUID.randomUUID();
        roomEvents.apply(withTimestamp(ContractExamples.readWithFreshIds("room-created.json", roomId), CREATED_AT));
        return roomId;
    }

    private static String roomDeleted(UUID roomId, Instant timestamp) {
        return withTimestamp(ContractExamples.readWithFreshIds("room-deleted.json", roomId), timestamp);
    }

    private static String withTimestamp(String event, Instant timestamp) {
        return event.replaceFirst("\"timestamp\": \"[^\"]+\"", "\"timestamp\": \"" + timestamp + "\"");
    }

    private UUID booking(UUID roomId, Instant start, Instant end, String status) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO booking (id, room_id, organizer, title, start_at, end_at, expected_attendees, status,
                                     created_at, updated_at)
                VALUES (?, ?, 'ada.lovelace@campus.example', 'Lecture', ?, ?, 5, ?, ?, ?)
                """).params(id, roomId, Timestamp.from(start), Timestamp.from(end), status,
                Timestamp.from(CREATED_AT), Timestamp.from(CREATED_AT)).update();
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
        return jdbc.sql("SELECT payload FROM outbox WHERE topic = ? AND event_key = ? ORDER BY id")
                .params(BookingEvents.TOPIC, roomId.toString())
                .query(String.class)
                .list();
    }

    private List<String> outboxEventTypes(UUID roomId) {
        return jdbc.sql("SELECT event_type FROM outbox WHERE topic = ? AND event_key = ? ORDER BY id")
                .params(BookingEvents.TOPIC, roomId.toString())
                .query(String.class)
                .list();
    }
}

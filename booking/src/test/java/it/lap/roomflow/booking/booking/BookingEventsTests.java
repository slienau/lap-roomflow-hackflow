package it.lap.roomflow.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/**
 * Every successful change of a booking writes exactly one event to the outbox in its transaction, a rejected request
 * none (docs/services/booking.md#events), and the relay brings them to {@code bookings.events} keyed by room. Every
 * test books its own room, so the outbox rows of a room are the events of that test.
 */
class BookingEventsTests extends BookingApiTestSupport {

    @Test
    void createWritesOneBookingCreated() {
        UUID roomId = room();

        String id = create(roomId, at(9), at(10));

        List<String> events = outboxPayloads(roomId);
        assertThat(events).extracting(BookingEventsTests::eventType).containsExactly("BOOKING_CREATED");
        String event = events.getFirst();
        assertThat((String) JsonPath.read(event, "$.booking.id")).isEqualTo(id);
        assertThat((String) JsonPath.read(event, "$.booking.status")).isEqualTo("CONFIRMED");
        assertThat((String) JsonPath.read(event, "$.timestamp")).isEqualTo(NOW.toString());
        assertThat((String) JsonPath.read(event, "$.booking.createdAt")).isEqualTo(NOW.toString());
        assertThat(event).doesNotContain("reason");
    }

    @Test
    void updateWritesOneBookingUpdated() {
        UUID roomId = room();
        String id = create(roomId, at(9), at(10));

        assertThat(put(id, update(roomId, at(9), at(11), 7, null))).hasStatusOk();

        List<String> events = outboxPayloads(roomId);
        assertThat(events).extracting(BookingEventsTests::eventType)
                .containsExactly("BOOKING_CREATED", "BOOKING_UPDATED");
        assertThat((String) JsonPath.read(events.getLast(), "$.booking.end")).isEqualTo(at(11).toString());
        assertThat((Integer) JsonPath.read(events.getLast(), "$.booking.expectedAttendees")).isEqualTo(7);
    }

    @Test
    void updateWithoutChangesStillWritesOneBookingUpdated() {
        UUID roomId = room();
        String id = create(roomId, at(9), at(10));

        assertThat(put(id, update(roomId, at(9), at(10), 5, null))).hasStatusOk();

        assertThat(outboxPayloads(roomId)).extracting(BookingEventsTests::eventType)
                .containsExactly("BOOKING_CREATED", "BOOKING_UPDATED");
    }

    @Test
    void deleteWritesOneBookingCancelledByUser() {
        UUID roomId = room();
        String id = create(roomId, at(9), at(10));

        assertThat(mvc.delete().uri("/bookings/{id}", id).exchange()).hasStatus(HttpStatus.NO_CONTENT);

        List<String> events = outboxPayloads(roomId);
        assertThat(events).extracting(BookingEventsTests::eventType)
                .containsExactly("BOOKING_CREATED", "BOOKING_CANCELLED");
        assertThat((String) JsonPath.read(events.getLast(), "$.reason")).isEqualTo("USER");
        assertThat((String) JsonPath.read(events.getLast(), "$.booking.status")).isEqualTo("CANCELLED");
    }

    @Test
    void cancellingPutWritesOneBookingCancelledByUser() {
        UUID roomId = room();
        String id = create(roomId, at(9), at(10));

        assertThat(put(id, "{\"status\": \"CANCELLED\"}")).hasStatusOk();

        List<String> events = outboxPayloads(roomId);
        assertThat(events).extracting(BookingEventsTests::eventType)
                .containsExactly("BOOKING_CREATED", "BOOKING_CANCELLED");
        assertThat((String) JsonPath.read(events.getLast(), "$.reason")).isEqualTo("USER");
    }

    @Test
    void rejectedRequestsWriteNoEvent() {
        UUID roomId = room();
        String id = create(roomId, at(9), at(10));

        // 400: invalid fields
        assertThat(post(body(roomId, at(12), at(11), 5))).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(put(id, update(roomId, at(10), at(9), 5, null))).hasStatus(HttpStatus.BAD_REQUEST);
        // 409: capacity and overlap
        assertThat(post(body(roomId, at(12), at(13), CAPACITY + 1))).hasStatus(HttpStatus.CONFLICT);
        assertThat(post(body(roomId, at(9), at(10), 5))).hasStatus(HttpStatus.CONFLICT);
        assertThat(put(id, update(roomId, at(9), at(10), CAPACITY + 1, null))).hasStatus(HttpStatus.CONFLICT);
        // the first cancel writes one event, the second is a 409 and writes none
        assertThat(mvc.delete().uri("/bookings/{id}", id).exchange()).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(mvc.delete().uri("/bookings/{id}", id).exchange()).hasStatus(HttpStatus.CONFLICT);
        assertThat(put(id, "{\"status\": \"CANCELLED\"}")).hasStatus(HttpStatus.CONFLICT);

        assertThat(outboxPayloads(roomId)).extracting(BookingEventsTests::eventType)
                .containsExactly("BOOKING_CREATED", "BOOKING_CANCELLED");
    }

    /**
     * Analytics drops a booking event older than the one it stored, and the clock is read before the row is locked,
     * so a change that overtook another must not move {@code updated_at}, and with it the event timestamp, back.
     */
    @Test
    void updatedAtAndEventTimestampNeverMoveBackwards() {
        UUID roomId = room();
        String id = create(roomId, at(9), at(10));
        Instant ahead = NOW.plus(Duration.ofMinutes(5));
        setUpdatedAt(id, ahead);

        assertThat(put(id, update(roomId, at(9), at(11), 5, null))).hasStatusOk();
        assertThat(updatedAt(id)).isEqualTo(ahead);
        assertThat(mvc.delete().uri("/bookings/{id}", id).exchange()).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(updatedAt(id)).isEqualTo(ahead);

        assertThat(outboxPayloads(roomId)).extracting(event -> (String) JsonPath.read(event, "$.timestamp"))
                .containsExactly(NOW.toString(), ahead.toString(), ahead.toString());
    }

    private List<String> outboxPayloads(UUID roomId) {
        return jdbc.sql("SELECT payload FROM outbox WHERE topic = ? AND message_key = ? ORDER BY id")
                .params(BookingEvents.TOPIC, roomId.toString())
                .query(String.class)
                .list();
    }

    private void setUpdatedAt(String id, Instant updatedAt) {
        jdbc.sql("UPDATE booking SET updated_at = ? WHERE id = ?")
                .params(Timestamp.from(updatedAt), UUID.fromString(id)).update();
    }

    private Instant updatedAt(String id) {
        return jdbc.sql("SELECT updated_at FROM booking WHERE id = ?").param(UUID.fromString(id))
                .query(Timestamp.class).single().toInstant();
    }

    private static String eventType(String event) {
        return JsonPath.read(event, "$.eventType");
    }
}

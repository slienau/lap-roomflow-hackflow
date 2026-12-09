package it.lap.roomflow.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.ConsumerFactory;

/**
 * Every successful change of a booking writes exactly one event to the outbox in its transaction, a rejected request
 * none (docs/services/booking.md#events), and the relay brings them to {@code bookings.events} keyed by room. Every
 * test books its own room, so the outbox rows of a room are the events of that test.
 */
class BookingEventsTests extends BookingApiTestSupport {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired
    private ConsumerFactory<String, String> consumerFactory;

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
        // The event_type column repeats the payload's eventType.
        assertThat(outboxEventTypes(roomId)).containsExactly("BOOKING_CREATED", "BOOKING_CANCELLED");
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

    @Test
    void publishesEventsToBookingsTopicKeyedByRoom() {
        UUID roomId = room();
        try (Consumer<String, String> consumer = subscribe()) {
            String first = create(roomId, at(9), at(10));
            String second = create(roomId, at(11), at(12));
            assertThat(put(first, update(roomId, at(9), at(10), 8, null))).hasStatusOk();
            assertThat(mvc.delete().uri("/bookings/{id}", first).exchange()).hasStatus(HttpStatus.NO_CONTENT);
            assertThat(put(second, "{\"status\": \"CANCELLED\"}")).hasStatusOk();

            List<ConsumerRecord<String, String>> received = new ArrayList<>();
            await().atMost(TIMEOUT).untilAsserted(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(received::add);
                assertThat(received.stream().filter(record -> roomId.toString().equals(record.key()))).hasSize(5);
            });
            List<ConsumerRecord<String, String>> ofRoom = received.stream()
                    .filter(record -> roomId.toString().equals(record.key()))
                    .toList();
            // One room is one partition, so the events arrive in the order of the changes.
            assertThat(ofRoom).extracting(record -> eventType(record.value())).containsExactly(
                    "BOOKING_CREATED", "BOOKING_CREATED", "BOOKING_UPDATED", "BOOKING_CANCELLED", "BOOKING_CANCELLED");
            assertThat(ofRoom).extracting(record -> (String) JsonPath.read(record.value(), "$.booking.id"))
                    .containsExactly(first, second, first, first, second);
            assertThat(ofRoom).extracting(record -> (String) JsonPath.read(record.value(), "$.booking.roomId"))
                    .containsOnly(roomId.toString());
        }
    }

    private Consumer<String, String> subscribe() {
        Properties overrides = new Properties();
        // bookings.events may not exist yet in this broker; refresh metadata quickly to see it once created.
        overrides.put(ConsumerConfig.METADATA_MAX_AGE_CONFIG, "500");
        Consumer<String, String> consumer = consumerFactory.createConsumer(
                "test-bookings-reader-" + UUID.randomUUID(), null, null, overrides);
        consumer.subscribe(List.of(BookingEvents.TOPIC));
        return consumer;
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

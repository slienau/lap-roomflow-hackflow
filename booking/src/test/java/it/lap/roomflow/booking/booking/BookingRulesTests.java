package it.lap.roomflow.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import it.lap.roomflow.booking.room.RoomReplicaRepository;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.IllegalTransactionStateException;

/**
 * The business rules of POST and PUT /bookings (docs/services/booking.md#api): capacity, overlap with other active
 * bookings, and the room lock that keeps two concurrent requests from both getting the same slot. The intervals are
 * compared in SQL, so these tests run against the real PostgreSQL.
 */
class BookingRulesTests extends BookingApiTestSupport {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private RoomReplicaRepository rooms;

    static Stream<Arguments> overlappingIntervals() {
        // The existing booking is [10:00, 12:00).
        return Stream.of(
                Arguments.argumentSet("identical", at(10), at(12)),
                Arguments.argumentSet("partial at the start", at(9), at(11)),
                Arguments.argumentSet("partial at the end", at(11), at(13)),
                Arguments.argumentSet("containing", at(9), at(13)),
                Arguments.argumentSet("contained", at(10).plus(Duration.ofMinutes(30)), at(11)));
    }

    @ParameterizedTest
    @MethodSource("overlappingIntervals")
    void rejectsOverlappingBooking(Instant start, Instant end) {
        UUID roomId = room();
        String existing = create(roomId, at(10), at(12));

        MvcTestResult result = post(body(roomId, start, end, 5));

        assertConflict(result, "BOOKING_OVERLAP", "/bookings");
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo(
                "Room A-101 is already booked from %s to %s (booking %s)".formatted(at(10), at(12), existing));
    }

    @Test
    void acceptsBackToBackBookings() {
        UUID roomId = room();
        create(roomId, at(10), at(12));

        assertThat(post(body(roomId, at(9), at(10), 5))).hasStatus(HttpStatus.CREATED);
        assertThat(post(body(roomId, at(12), at(13), 5))).hasStatus(HttpStatus.CREATED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANCELLED", "NO_SHOW"})
    void ignoresInactiveBookings(String status) {
        UUID roomId = room();
        setStatus(create(roomId, at(10), at(12)), status);

        assertThat(post(body(roomId, at(10), at(12), 5))).hasStatus(HttpStatus.CREATED);
    }

    @Test
    void rejectsOverlapWithCheckedInBooking() {
        UUID roomId = room();
        setStatus(create(roomId, at(10), at(12)), "CHECKED_IN");

        assertConflict(post(body(roomId, at(11), at(13), 5)), "BOOKING_OVERLAP", "/bookings");
    }

    @Test
    void ignoresBookingsOfOtherRooms() {
        create(room(), at(10), at(12));

        assertThat(post(body(room(), at(10), at(12), 5))).hasStatus(HttpStatus.CREATED);
    }

    @Test
    void acceptsAttendeesEqualToCapacity() {
        assertThat(post(body(room(10, false), at(10), at(11), 10))).hasStatus(HttpStatus.CREATED);
    }

    @Test
    void rejectsAttendeesAboveCapacity() {
        MvcTestResult result = post(body(room(10, false), at(10), at(11), 11));

        assertConflict(result, "CAPACITY_EXCEEDED", "/bookings");
        assertThat(result).bodyJson().extractingPath("$.detail")
                .isEqualTo("Room A-101 has a capacity of 10, but 11 attendees are expected");
    }

    @Test
    void reportsCapacityBeforeOverlap() {
        UUID roomId = room(10, false);
        create(roomId, at(10), at(12));

        assertConflict(post(body(roomId, at(10), at(12), 11)), "CAPACITY_EXCEEDED", "/bookings");
    }

    @Test
    void reportsInvalidFieldsBeforeBusinessRules() {
        UUID roomId = room(10, false);
        create(roomId, at(10), at(12));

        MvcTestResult result = post(body(roomId, at(10), at(12), 11).replace("\"Lecture\"", "\" \""));

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray().containsExactly("title");
        assertThat(result).bodyJson().doesNotHavePath("$.code");
    }

    @Test
    void rejectsUpdateIntoAnotherBooking() {
        UUID roomId = room();
        String other = create(roomId, at(10), at(11));
        String id = create(roomId, at(12), at(13));

        MvcTestResult result = put(id, update(roomId, at(10).plus(Duration.ofMinutes(30)), at(12), 5, null));

        assertConflict(result, "BOOKING_OVERLAP", "/bookings/" + id);
        assertThat(result).bodyJson().extractingPath("$.detail").asString().endsWith("(booking " + other + ")");
    }

    @Test
    void acceptsUpdateOverlappingOnlyItself() {
        UUID roomId = room();
        String id = create(roomId, at(10), at(12));

        assertThat(put(id, update(roomId, at(11), at(13), 5, null))).hasStatusOk();
    }

    @Test
    void rejectsUpdateAboveCapacity() {
        UUID roomId = room(10, false);
        String id = create(roomId, at(10), at(12));

        assertConflict(put(id, update(roomId, at(10), at(12), 11, null)), "CAPACITY_EXCEEDED", "/bookings/" + id);
    }

    @Test
    void rechecksCapacityAgainstCurrentRoomOnEveryUpdate() {
        UUID roomId = room();
        String id = create(roomId, at(10), at(12));
        jdbc.sql("UPDATE room_replica SET capacity = 4 WHERE id = ?").param(roomId).update();

        // Only the title changes, but PUT replaces the whole booking, so the rules apply to all of it.
        MvcTestResult result = put(id, update(roomId, at(10), at(12), 5, null).replace("\"Lecture\"", "\"Seminar\""));

        assertConflict(result, "CAPACITY_EXCEEDED", "/bookings/" + id);
    }

    @Test
    void cancelsBookingAboveCurrentCapacity() {
        UUID roomId = room();
        String viaPut = create(roomId, at(10), at(11));
        String viaDelete = create(roomId, at(12), at(13));
        jdbc.sql("UPDATE room_replica SET capacity = 4 WHERE id = ?").param(roomId).update();

        assertThat(put(viaPut, """
                {"status": "CANCELLED"}
                """)).hasStatusOk();
        assertThat(mvc.delete().uri("/bookings/{id}", viaDelete).exchange()).hasStatus(HttpStatus.NO_CONTENT);
    }

    @Test
    void reportsStatusTransitionBeforeBusinessRules() {
        UUID roomId = room(10, false);
        String cancelled = create(roomId, at(10), at(12));
        mvc.delete().uri("/bookings/{id}", cancelled).exchange();
        create(roomId, at(10), at(12));

        MvcTestResult result = put(cancelled, update(roomId, at(10), at(12), 11, null));

        assertConflict(result, "ILLEGAL_STATUS_TRANSITION", "/bookings/" + cancelled);
    }

    /**
     * Acceptance criterion: two concurrent identical requests, exactly one 201 and one 409. The test holds the room
     * lock itself until both requests wait for it; without that gate, the second request would usually start after
     * the first committed and pass even without the lock.
     */
    @Test
    void acceptsOnlyOneOfTwoConcurrentIdenticalRequests() throws Exception {
        UUID roomId = room();
        String request = body(roomId, at(10), at(11), 5);
        List<MvcTestResult> results = new ArrayList<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            List<Future<MvcTestResult>> requests;
            try (Connection gate = dataSource.getConnection()) {
                gate.setAutoCommit(false);
                lockRoom(gate, roomId);
                requests = List.of(executor.submit(() -> post(request)), executor.submit(() -> post(request)));
                await("both requests wait for the room lock").atMost(Duration.ofSeconds(10))
                        .until(this::sessionsWaitingForLock, waiting -> waiting == 2);
                gate.commit();
            }
            for (Future<MvcTestResult> response : requests) {
                results.add(response.get(30, TimeUnit.SECONDS));
            }
        }

        assertThat(results).extracting(result -> result.getResponse().getStatus())
                .containsExactlyInAnyOrder(HttpStatus.CREATED.value(), HttpStatus.CONFLICT.value());
        MvcTestResult rejected = results.stream()
                .filter(result -> result.getResponse().getStatus() == HttpStatus.CONFLICT.value())
                .findFirst().orElseThrow();
        assertConflict(rejected, "BOOKING_OVERLAP", "/bookings");
        assertThat(jdbc.sql("SELECT count(*) FROM booking WHERE room_id = ?").param(roomId).query(Long.class).single())
                .isEqualTo(1L);
    }

    @Test
    void locksRoomOnlyInsideATransaction() {
        UUID roomId = room();

        // Outside a transaction, the lock would end with the statement and FOR UPDATE would protect nothing.
        assertThatThrownBy(() -> rooms.findBookableForUpdate(roomId))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private void assertConflict(MvcTestResult result, String code, String instance) {
        assertThat(result).hasStatus(HttpStatus.CONFLICT).hasContentType(PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo(code);
        assertThat(result).bodyJson().extractingPath("$.instance").isEqualTo(instance);
        assertThat(result).bodyJson().doesNotHavePath("$.errors");
    }

    private void setStatus(String bookingId, String status) {
        // Check-in and no-show are not reachable through the API; the consumer and the sweep set them.
        jdbc.sql("UPDATE booking SET status = ? WHERE id = ?").params(status, UUID.fromString(bookingId)).update();
    }

    private static void lockRoom(Connection connection, UUID roomId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT id FROM room_replica WHERE id = ? FOR UPDATE")) {
            select.setObject(1, roomId);
            select.executeQuery().close();
        }
    }

    /** Database sessions blocked on a lock: the requests queue on the room row behind the test's transaction. */
    private long sessionsWaitingForLock() {
        return jdbc.sql("SELECT count(DISTINCT pid) FROM pg_locks WHERE NOT granted").query(Long.class).single();
    }
}

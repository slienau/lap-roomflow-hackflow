package it.lap.roomflow.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import it.lap.roomflow.booking.TestcontainersConfiguration;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The no-show sweep against a real PostgreSQL (docs/services/booking.md#check-in-and-no-show), with the defaults
 * {@code CHECKIN_WINDOW=PT15M} and {@code NO_SHOW_GRACE=PT2M}. The test calls the sweep with its own {@code now};
 * the long interval keeps scheduled runs out of the way. Every test uses its own rooms.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "roomflow.no-show.sweep-interval=PT1H")
class NoShowSweepTests {

    private static final Instant START = Instant.parse("2026-12-09T10:00:00Z");
    private static final Instant WINDOW_END = START.plus(Duration.ofMinutes(15));
    private static final Duration GRACE = Duration.ofMinutes(2);

    @Autowired
    private NoShowSweep sweep;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void marksNoShowOnceTheConsumerHasCaughtUpToTheWindowEnd() {
        UUID room = UUID.randomUUID();
        UUID id = booking(room, START, START.plus(Duration.ofHours(1)), "CONFIRMED");
        lastReading(room, WINDOW_END);

        sweep.sweep(WINDOW_END.plusSeconds(1));

        assertThat(status(id)).isEqualTo("NO_SHOW");
        List<String> events = outboxPayloads(room);
        assertThat(events).hasSize(1);
        assertThat((String) JsonPath.read(events.getFirst(), "$.eventType")).isEqualTo("BOOKING_NO_SHOW");
        assertThat((String) JsonPath.read(events.getFirst(), "$.booking.status")).isEqualTo("NO_SHOW");
    }

    @Test
    void waitsForALaggingConsumerUntilTheGraceHasPassed() {
        UUID room = UUID.randomUUID();
        UUID id = booking(room, START, START.plus(Duration.ofHours(1)), "CONFIRMED");
        lastReading(room, WINDOW_END.minusSeconds(1));

        sweep.sweep(WINDOW_END.plus(GRACE).minusSeconds(1));
        assertThat(status(id)).isEqualTo("CONFIRMED");

        sweep.sweep(WINDOW_END.plus(GRACE));
        assertThat(status(id)).isEqualTo("NO_SHOW");
    }

    @Test
    void withoutAnyReadingFallsBackToTheGrace() {
        UUID room = UUID.randomUUID();
        UUID id = booking(room, START, START.plus(Duration.ofHours(1)), "CONFIRMED");

        sweep.sweep(WINDOW_END.plus(GRACE).minusSeconds(1));
        assertThat(status(id)).isEqualTo("CONFIRMED");

        sweep.sweep(WINDOW_END.plus(GRACE));
        assertThat(status(id)).isEqualTo("NO_SHOW");
    }

    @Test
    void neverBeforeTheWindowEnd() {
        UUID room = UUID.randomUUID();
        UUID id = booking(room, START, START.plus(Duration.ofHours(1)), "CONFIRMED");
        lastReading(room, WINDOW_END.minusSeconds(5));

        sweep.sweep(WINDOW_END.minusSeconds(1));

        assertThat(status(id)).isEqualTo("CONFIRMED");
        assertThat(outboxPayloads(room)).isEmpty();
    }

    @Test
    void windowOfAShortBookingEndsAtItsEnd() {
        UUID room = UUID.randomUUID();
        Instant end = START.plus(Duration.ofMinutes(5));
        UUID id = booking(room, START, end, "CONFIRMED");
        lastReading(room, end);

        sweep.sweep(end);

        assertThat(status(id)).isEqualTo("NO_SHOW");
    }

    @Test
    void leavesBookingsThatAreNotConfirmedAlone() {
        UUID room = UUID.randomUUID();
        UUID checkedIn = booking(room, START, START.plus(Duration.ofHours(1)), "CHECKED_IN");
        UUID otherRoom = UUID.randomUUID();
        UUID cancelled = booking(otherRoom, START, START.plus(Duration.ofHours(1)), "CANCELLED");
        lastReading(room, WINDOW_END);
        lastReading(otherRoom, WINDOW_END);

        sweep.sweep(WINDOW_END.plus(GRACE));

        assertThat(status(checkedIn)).isEqualTo("CHECKED_IN");
        assertThat(status(cancelled)).isEqualTo("CANCELLED");
        assertThat(outboxPayloads(room)).isEmpty();
        assertThat(outboxPayloads(otherRoom)).isEmpty();
    }

    @Test
    void aSecondSweepPublishesNothingMore() {
        UUID room = UUID.randomUUID();
        UUID id = booking(room, START, START.plus(Duration.ofHours(1)), "CONFIRMED");
        lastReading(room, WINDOW_END);

        sweep.sweep(WINDOW_END.plusSeconds(1));
        sweep.sweep(WINDOW_END.plusSeconds(20));

        assertThat(status(id)).isEqualTo("NO_SHOW");
        assertThat(outboxPayloads(room)).hasSize(1);
    }

    private UUID booking(UUID roomId, Instant start, Instant end, String status) {
        UUID id = UUID.randomUUID();
        Timestamp created = Timestamp.from(START.minus(Duration.ofDays(1)));
        jdbc.sql("""
                INSERT INTO booking (id, room_id, organizer, title, start_at, end_at, expected_attendees, status,
                                     created_at, updated_at)
                VALUES (?, ?, 'ada.lovelace@campus.example', 'Lecture', ?, ?, 10, ?, ?, ?)
                """).params(id, roomId, Timestamp.from(start), Timestamp.from(end), status, created, created)
                .update();
        return id;
    }

    private void lastReading(UUID roomId, Instant at) {
        jdbc.sql("INSERT INTO room_last_reading (room_id, reading_at) VALUES (?, ?)")
                .params(roomId, Timestamp.from(at)).update();
    }

    private String status(UUID id) {
        return jdbc.sql("SELECT status FROM booking WHERE id = ?").param(id).query(String.class).single();
    }

    private List<String> outboxPayloads(UUID roomId) {
        return jdbc.sql("SELECT payload FROM outbox WHERE event_key = ? ORDER BY id").param(roomId.toString())
                .query(String.class).list();
    }
}

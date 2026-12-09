package it.lap.roomflow.booking.reading;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import it.lap.roomflow.booking.TestcontainersConfiguration;
import it.lap.roomflow.booking.booking.NoShowSweep;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Readings and the no-show sweep together against a real PostgreSQL (docs/services/booking.md#check-in-and-no-show):
 * one transition per booking, and the back-to-back case. Defaults {@code CHECKIN_WINDOW=PT15M},
 * {@code NO_SHOW_GRACE=PT2M}; the long interval keeps scheduled sweeps out of the way.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "roomflow.no-show.sweep-interval=PT1H")
class CheckInAndNoShowTests {

    private static final Instant START = Instant.parse("2026-12-09T10:00:00Z");
    private static final Instant WINDOW_END = START.plus(Duration.ofMinutes(15));
    private static final Duration GRACE = Duration.ofMinutes(2);

    @Autowired
    private SensorReadingService readings;

    @Autowired
    private NoShowSweep sweep;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void readingAndSweepAtOncePublishExactlyOneStatusEvent() throws Exception {
        // Both writers may change each booking: the reading lies in the window, and the sweep runs after the grace.
        // Each round inserts its booking just before the race, so the sweep has exactly that one candidate.
        int rounds = 20;
        List<UUID> rooms = new ArrayList<>();
        List<UUID> bookings = new ArrayList<>();

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < rounds; i++) {
                UUID room = UUID.randomUUID();
                rooms.add(room);
                bookings.add(booking(room, START, START.plus(Duration.ofHours(1))));
                CyclicBarrier bothReady = new CyclicBarrier(2);
                Future<?> reading = executor.submit(() -> {
                    bothReady.await();
                    readings.apply(parse(SensorReadingServiceTests.reading(room, START.plusSeconds(30), 5)));
                    return null;
                });
                Future<?> sweeping = executor.submit(() -> {
                    bothReady.await();
                    sweep.sweep(WINDOW_END.plus(GRACE));
                    return null;
                });
                reading.get();
                sweeping.get();
            }
        } finally {
            executor.shutdownNow();
        }

        for (int i = 0; i < rounds; i++) {
            List<String> events = outboxPayloads(rooms.get(i));
            assertThat(events).as("status events of booking %s", bookings.get(i)).hasSize(1);
            String type = JsonPath.read(events.getFirst(), "$.eventType");
            assertThat(type).isIn("BOOKING_CHECKED_IN", "BOOKING_NO_SHOW");
            assertThat("BOOKING_" + status(bookings.get(i))).isEqualTo(type);
        }
    }

    @Test
    void noShowFollowedBackToBackByAnAttendedBookingStaysNoShow() {
        UUID room = UUID.randomUUID();
        Instant change = START.plus(Duration.ofMinutes(5));
        UUID noShow = booking(room, START, change);
        UUID attended = booking(room, change, START.plus(Duration.ofHours(1)));

        // Nobody in the first booking; people arrive for the second.
        readings.apply(parse(SensorReadingServiceTests.reading(room, START.plusSeconds(30), 0)));
        readings.apply(parse(SensorReadingServiceTests.reading(room, change, 12)));
        sweep.sweep(change.plusSeconds(1));
        readings.apply(parse(SensorReadingServiceTests.reading(room, change.plusSeconds(30), 12)));
        sweep.sweep(change.plus(Duration.ofMinutes(30)));

        assertThat(status(noShow)).isEqualTo("NO_SHOW");
        assertThat(status(attended)).isEqualTo("CHECKED_IN");
        assertThat(outboxPayloads(room)).extracting(event -> (String) JsonPath.read(event, "$.eventType"))
                .containsExactlyInAnyOrder("BOOKING_NO_SHOW", "BOOKING_CHECKED_IN");
    }

    private SensorReading parse(String json) {
        return jsonMapper.readValue(json, SensorReading.class);
    }

    private UUID booking(UUID roomId, Instant start, Instant end) {
        UUID id = UUID.randomUUID();
        Timestamp created = Timestamp.from(START.minus(Duration.ofDays(1)));
        jdbc.sql("""
                INSERT INTO booking (id, room_id, organizer, title, start_at, end_at, expected_attendees, status,
                                     created_at, updated_at)
                VALUES (?, ?, 'ada.lovelace@campus.example', 'Lecture', ?, ?, 10, 'CONFIRMED', ?, ?)
                """).params(id, roomId, Timestamp.from(start), Timestamp.from(end), created, created).update();
        return id;
    }

    private String status(UUID id) {
        return jdbc.sql("SELECT status FROM booking WHERE id = ?").param(id).query(String.class).single();
    }

    private List<String> outboxPayloads(UUID roomId) {
        return jdbc.sql("SELECT payload FROM outbox WHERE event_key = ? ORDER BY id").param(roomId.toString())
                .query(String.class).list();
    }
}

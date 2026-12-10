package it.lap.roomflow.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;

import it.lap.roomflow.booking.TestcontainersConfiguration;
import it.lap.roomflow.booking.room.ContractExamples;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The demo-history seed against a real database (docs/services/booking.md#demo-history). Each test runs in a
 * transaction that is rolled back, and starts from a database without bookings and without the marker: the seeder
 * joins that transaction, so the other tests' bookings are untouched. Same context configuration as
 * BookingApplicationTests, so the context is shared.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@Transactional
class DemoHistorySeederTests {

    @Autowired
    private DemoHistorySeeder seeder;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper jsonMapper;

    /** The plan depends on the weekday, so the tests seed for a fixed day instead of the day CI runs on. */
    private static final Instant NOW = Instant.parse("2026-12-10T11:40:00Z");

    private long lastOutboxId;

    @BeforeEach
    void emptyDatabase() {
        jdbc.sql("DELETE FROM demo_history").update();
        jdbc.sql("DELETE FROM booking").update();
        lastOutboxId = jdbc.sql("SELECT coalesce(max(id), 0) FROM outbox").query(Long.class).single();
    }

    @Test
    void seedsOnceWithOneCreatedAndOneDecisionEventPerBooking() {
        int seeded = seeder.seed(NOW);

        assertThat(seeded).isEqualTo(DemoHistoryPlan.plan(NOW).size());
        assertThat(seeder.seed(NOW)).as("second run").isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM booking WHERE created_at >= :now")
                .param("now", Timestamp.from(NOW)).query(Long.class).single()).as("made after now").isZero();
        assertThat(count("SELECT count(*) FROM booking")).isEqualTo(seeded);
        assertThat(count("SELECT count(*) FROM booking WHERE title NOT LIKE '%[history]'")).isZero();
        assertThat(count("SELECT count(*) FROM booking WHERE status NOT IN ('CHECKED_IN', 'NO_SHOW')")).isZero();
        assertThat(count("SELECT bookings FROM demo_history")).isEqualTo(seeded);

        List<JsonNode> events = newEvents();
        assertThat(events).hasSize(2 * seeded);
        Map<String, List<JsonNode>> byBooking = events.stream()
                .collect(Collectors.groupingBy(event -> event.get("booking").get("id").asString()));
        assertThat(byBooking).hasSize(seeded);
        byBooking.values().forEach(life -> {
            assertThat(life.get(0).get("eventType").asString()).isEqualTo("BOOKING_CREATED");
            assertThat(life.get(0).get("booking").get("status").asString()).isEqualTo("CONFIRMED");
            assertThat(life.get(0).get("timestamp")).isEqualTo(life.get(0).get("booking").get("createdAt"));
            assertThat(life.get(1).get("eventType").asString()).isIn("BOOKING_CHECKED_IN", "BOOKING_NO_SHOW");
            assertThat(instant(life.get(1), "timestamp")).isAfter(instant(life.get(1).get("booking"), "start"));
        });
        // Written in the order of their timestamps, so consumers see the history as it happened.
        List<String> timestamps = events.stream().map(event -> event.get("timestamp").asString()).toList();
        assertThat(timestamps).isSortedAccordingTo((a, b) -> Instant.parse(a).compareTo(Instant.parse(b)));
    }

    @Test
    void seededEventsHaveTheShapeOfTheContractExamples() {
        seeder.seed(NOW);

        for (JsonNode event : newEvents()) {
            String example = switch (event.get("eventType").asString()) {
                case "BOOKING_CREATED" -> "booking-created.json";
                case "BOOKING_CHECKED_IN" -> "booking-checked-in.json";
                case "BOOKING_NO_SHOW" -> "booking-no-show.json";
                default -> throw new AssertionError("Unexpected event " + event);
            };
            assertThat(fields(event)).isEqualTo(fields(jsonMapper.readTree(ContractExamples.read(example))));
        }
    }

    @Test
    void seededEventsGoToBookingsEventsKeyedByRoom() {
        seeder.seed(NOW);

        List<Map<String, Object>> rows = jdbc.sql("""
                        SELECT topic, event_key, payload FROM outbox WHERE id > :last ORDER BY id
                        """)
                .param("last", lastOutboxId).query().listOfRows();
        assertThat(rows).isNotEmpty().allSatisfy(row -> {
            assertThat(row.get("topic")).isEqualTo("bookings.events");
            JsonNode payload = jsonMapper.readTree((String) row.get("payload"));
            assertThat(row.get("event_key")).isEqualTo(payload.get("booking").get("roomId").asString());
        });
    }

    @Test
    void skipsADatabaseThatAlreadyHasBookings() {
        jdbc.sql("""
                        INSERT INTO booking (id, room_id, organizer, title, start_at, end_at, expected_attendees,
                                             status, created_at, updated_at)
                        VALUES (:id, :room, 'ada.lovelace@campus.example', 'Live booking',
                                now() + interval '1 day', now() + interval '25 hours', 5, 'CONFIRMED', now(), now())
                        """)
                .param("id", UUID.randomUUID())
                .param("room", UUID.fromString("00000000-0000-4000-a000-000000000101"))
                .update();

        assertThat(seeder.seed(NOW)).isZero();
        assertThat(count("SELECT count(*) FROM booking")).isEqualTo(1);
        assertThat(count("SELECT bookings FROM demo_history")).isZero();
        assertThat(newEvents()).isEmpty();
    }

    private List<JsonNode> newEvents() {
        return jdbc.sql("SELECT payload FROM outbox WHERE id > :last ORDER BY id")
                .param("last", lastOutboxId).query(String.class).list().stream()
                .map(jsonMapper::readTree).toList();
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    private static Instant instant(JsonNode node, String field) {
        return Instant.parse(node.get(field).asString());
    }

    /** The field paths of a JSON object, e.g. {@code booking.createdAt}. */
    private static Set<String> fields(JsonNode node) {
        Set<String> paths = new TreeSet<>();
        collect(node, "", paths);
        return paths;
    }

    private static void collect(JsonNode node, String prefix, Set<String> paths) {
        List<String> names = new ArrayList<>(node.propertyNames());
        for (String name : names) {
            String path = prefix + name;
            paths.add(path);
            if (node.get(name).isObject()) {
                collect(node.get(name), path + ".", paths);
            }
        }
    }
}

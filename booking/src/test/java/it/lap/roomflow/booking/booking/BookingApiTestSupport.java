package it.lap.roomflow.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import it.lap.roomflow.booking.TestcontainersConfiguration;
import it.lap.roomflow.booking.room.RoomEvents;
import java.io.UnsupportedEncodingException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * The setup and request helpers of the bookings API tests against a real PostgreSQL. The clock is declared here, so
 * every subclass has the same context configuration and they share one Spring context. Every test books its own
 * rooms, so tests never see each other's bookings.
 */
@Import({TestcontainersConfiguration.class, RoomEvents.class})
@SpringBootTest
@AutoConfigureMockMvc
abstract class BookingApiTestSupport {

    static final MediaType PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON;

    /** The service's clock in these tests (docs/guidelines.md#tests: tests inject a fixed clock). */
    static final Instant NOW = Instant.parse("2026-12-09T08:00:00Z");

    /** A day ahead, so no test runs into the "start not in the past" rule by accident. */
    static final Instant BASE = NOW.plus(1, ChronoUnit.DAYS);

    /** Capacity of the rooms created by {@link #room()}. */
    static final int CAPACITY = 100;

    /** Name of every room these tests create; room names need not be unique. */
    static final String ROOM_NAME = "A-101";

    /** Replaces the {@code clock} bean of {@code ClockConfig}; see {@link #clock()}. */
    @TestBean
    Clock clock;

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JdbcClient jdbc;

    static Clock clock() {
        return Clock.fixed(NOW, ZoneOffset.UTC);
    }

    UUID room() {
        return room(CAPACITY, false);
    }

    UUID room(boolean deleted) {
        return room(CAPACITY, deleted);
    }

    UUID room(int capacity, boolean deleted) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO room_replica (id, building_id, name, capacity, type, deleted, updated_at)
                VALUES (?, ?, ?, ?, 'MEETING', ?, now())
                """).params(id, UUID.randomUUID(), ROOM_NAME, capacity, deleted).update();
        return id;
    }

    String create(UUID roomId, Instant start, Instant end) {
        MvcTestResult result = post(body(roomId, start, end, 5));
        assertThat(result).hasStatus(HttpStatus.CREATED);
        return JsonPath.read(content(result), "$.id");
    }

    List<String> list(String query) {
        MvcTestResult result = mvc.get().uri("/bookings?" + query).exchange();
        assertThat(result).hasStatusOk();
        return JsonPath.read(content(result), "$[*].id");
    }

    MvcTestResult post(String json) {
        return mvc.post().uri("/bookings").contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }

    MvcTestResult put(String id, String json) {
        return mvc.put().uri("/bookings/{id}", id).contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }

    static String content(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString();
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    static Instant at(int hour) {
        return BASE.plus(Duration.ofHours(hour));
    }

    static String body(UUID roomId, Instant start, Instant end, int attendees) {
        return body(roomId, start.toString(), end.toString(), attendees);
    }

    static String body(UUID roomId, String start, String end, int attendees) {
        return """
                {"roomId": "%s", "organizer": "ada.lovelace@campus.example", "title": "Lecture",
                 "start": "%s", "end": "%s", "expectedAttendees": %d}
                """.formatted(roomId, start, end, attendees);
    }

    static String update(UUID roomId, Instant start, Instant end, int attendees, String status) {
        return """
                {"roomId": "%s", "organizer": "ada.lovelace@campus.example", "title": "Lecture",
                 "start": "%s", "end": "%s", "expectedAttendees": %d, "status": %s}
                """.formatted(roomId, start, end, attendees, status == null ? "null" : "\"" + status + "\"");
    }
}

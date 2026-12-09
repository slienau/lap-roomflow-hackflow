package it.lap.roomflow.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import it.lap.roomflow.booking.TestcontainersConfiguration;
import it.lap.roomflow.booking.room.ContractExamples;
import it.lap.roomflow.booking.room.RoomReplicaRepository;
import java.io.UnsupportedEncodingException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * The bookings API end to end against a real PostgreSQL (docs/services/booking.md#api, docs/api.md). Every test
 * books its own rooms, so tests never see each other's bookings.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class BookingControllerTests {

    private static final MediaType PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON;

    /** The service's clock in this test (docs/guidelines.md#tests: tests inject a fixed clock). */
    private static final Instant NOW = Instant.parse("2026-12-09T08:00:00Z");

    /** A day ahead, so no test runs into the "start not in the past" rule by accident. */
    private static final Instant BASE = NOW.plus(1, ChronoUnit.DAYS);

    /** Replaces the {@code clock} bean of {@code ClockConfig}; see {@link #clock()}. */
    @TestBean
    private Clock clock;

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private RoomReplicaRepository rooms;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Test
    void createsConfirmedBooking() {
        UUID roomId = room();

        MvcTestResult result = post(body(roomId, at(10), at(11), 5));

        assertThat(result).hasStatus(HttpStatus.CREATED);
        String id = JsonPath.read(content(result), "$.id");
        assertThat(result).headers().hasValue("Location", "bookings/" + id);
        assertThat(result).bodyJson().isLenientlyEqualTo("""
                {"roomId": "%s", "organizer": "ada.lovelace@campus.example", "title": "Lecture",
                 "start": "%s", "end": "%s", "expectedAttendees": 5, "status": "CONFIRMED"}
                """.formatted(roomId, at(10), at(11)));
        assertThat(result).bodyJson().extractingPath("$.createdAt").isNotNull();
    }

    @Test
    void returnsCreatedBooking() {
        UUID roomId = room();
        String id = create(roomId, at(10), at(11));

        MvcTestResult result = mvc.get().uri("/bookings/{id}", id).exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.id").isEqualTo(id);
        assertThat(result).bodyJson().extractingPath("$.start").isEqualTo(at(10).toString());
    }

    @Test
    void normalizesOffsetTimesToUtc() {
        UUID roomId = room();
        String start = at(10).atOffset(ZoneOffset.ofHours(1)).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);

        MvcTestResult result = post(body(roomId, start, at(11).toString(), 5));

        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result).bodyJson().extractingPath("$.start").isEqualTo(at(10).toString());
    }

    @Test
    void rejectsInvalidFieldsListingEachOne() {
        String invalid = """
                {"roomId": "%s", "organizer": "not-an-email", "title": " ",
                 "start": "%s", "expectedAttendees": 0}
                """.formatted(room(), at(10));

        MvcTestResult result = post(invalid);

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray()
                .containsExactlyInAnyOrder("end", "expectedAttendees", "organizer", "title");
        assertThat(result).bodyJson().extractingPath("$.instance").isEqualTo("/bookings");
    }

    @Test
    void rejectsEndBeforeStart() {
        MvcTestResult result = post(body(room(), at(11), at(10), 5));

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray().containsExactly("end");
    }

    @Test
    void rejectsStartInThePast() {
        Instant start = NOW.minus(Duration.ofMinutes(5));

        MvcTestResult result = post(body(room(), start, start.plus(Duration.ofHours(1)), 5));

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray().containsExactly("start");
    }

    @Test
    void rejectsUnknownRoom() {
        MvcTestResult result = post(body(UUID.randomUUID(), at(10), at(11), 5));

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("UNKNOWN_ROOM");
        assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray().containsExactly("roomId");
        assertThat(result).bodyJson().extractingPath("$.instance").isEqualTo("/bookings");
    }

    @Test
    void listsEveryInvalidFieldInOnePass() {
        String invalid = """
                {"roomId": "%s", "organizer": "ada.lovelace@campus.example", "title": " ",
                 "start": "%s", "end": "%s", "expectedAttendees": 5}
                """.formatted(UUID.randomUUID(), at(11), at(10));

        MvcTestResult result = post(invalid);

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        // Bean Validation (title), the interval (end) and the replica (roomId) are all reported at once.
        assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray()
                .containsExactly("end", "roomId", "title");
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("UNKNOWN_ROOM");
    }

    @Test
    void reportsUnknownStatusAsFieldError() {
        UUID roomId = room();
        String id = create(roomId, at(10), at(11));

        MvcTestResult result = put(id, update(roomId, at(10), at(11), 5, "FOO"));

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray().containsExactly("status");
    }

    @Test
    void reportsMalformedTimeAsFieldError() {
        MvcTestResult result = post(body(room(), "tomorrow", at(11).toString(), 5));

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray().containsExactly("start");
    }

    @Test
    void reportsNumberTooLargeAsFieldErrorEvenWhenCancelling() {
        String id = create(room(), at(10), at(11));

        MvcTestResult result = put(id, """
                {"status": "CANCELLED", "expectedAttendees": 3000000000}
                """);

        // A cancelling PUT ignores invalid fields, but the body must still be readable (booking.md#api).
        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray()
                .containsExactly("expectedAttendees");
        assertThat(mvc.get().uri("/bookings/{id}", id).exchange())
                .bodyJson().extractingPath("$.status").isEqualTo("CONFIRMED");
    }

    @Test
    void reportsFractionalAttendeesAsFieldError() {
        MvcTestResult result = post(body(room(), at(10), at(11), 5).replace("\"expectedAttendees\": 5",
                "\"expectedAttendees\": 1.5"));

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray()
                .containsExactly("expectedAttendees");
    }

    @Test
    void rejectsDeletedRoom() {
        UUID roomId = room(true);

        MvcTestResult result = post(body(roomId, at(10), at(11), 5));

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("UNKNOWN_ROOM");
    }

    @Test
    void rejectsMalformedJson() {
        MvcTestResult result = post("{not json");

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.instance").isEqualTo("/bookings");
        assertThat(result).bodyJson().doesNotHavePath("$.errors");
    }

    @Test
    void rejectsTruncatedJsonWithoutFieldErrors() {
        // Jackson reports the path [title] here, but the body is broken, not the title.
        MvcTestResult result = post("{\"title\": \"Lect");

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(PROBLEM_JSON);
        assertThat(result).bodyJson().doesNotHavePath("$.errors");
    }

    @Test
    void acceptsBookingForRoomJustCreatedInCatalog() throws Exception {
        UUID roomId = UUID.randomUUID();
        kafkaTemplate.send("catalog.rooms", roomId.toString(),
                ContractExamples.readWithFreshIds("room-created.json", roomId)).get();

        // The replica is filled asynchronously from catalog.rooms; Booking never asks Catalog (spec rule 2).
        await().atMost(Duration.ofSeconds(30)).until(() -> rooms.existsByIdAndDeletedFalse(roomId));

        assertThat(post(body(roomId, at(10), at(11), 80))).hasStatus(HttpStatus.CREATED);
    }

    @Test
    void returns404ForUnknownBooking() {
        MvcTestResult result = mvc.get().uri("/bookings/{id}", UUID.randomUUID()).exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND).hasContentType(PROBLEM_JSON);
    }

    @Test
    void returns400ForMalformedId() {
        assertThat(mvc.get().uri("/bookings/not-a-uuid").exchange())
                .hasStatus(HttpStatus.BAD_REQUEST).hasContentType(PROBLEM_JSON);
    }

    @Test
    void listsBookingsOverlappingTheRangeOrderedByStart() {
        UUID roomId = room();
        String late = create(roomId, at(14), at(15));
        String early = create(roomId, at(9), at(10));
        String middle = create(roomId, at(10), at(12));

        // [10:00, 14:00) overlaps the middle booking only: the others touch it back-to-back.
        assertThat(list("roomId=%s&from=%s&to=%s".formatted(roomId, at(10), at(14)))).containsExactly(middle);
        assertThat(list("roomId=%s&from=%s".formatted(roomId, at(10)))).containsExactly(middle, late);
        assertThat(list("roomId=%s&to=%s".formatted(roomId, at(10)))).containsExactly(early);
        assertThat(list("roomId=" + roomId)).containsExactly(early, middle, late);
    }

    @Test
    void listsNothingForEmptyRange() {
        UUID roomId = room();
        create(roomId, at(9), at(13));

        // The booking spans [10:00, 12:00], so it would pass end > from and start < to on their own.
        assertThat(list("roomId=%s&from=%s&to=%s".formatted(roomId, at(12), at(10)))).isEmpty();
        assertThat(list("roomId=%s&from=%s&to=%s".formatted(roomId, at(11), at(11)))).isEmpty();
    }

    @Test
    void listsCancelledBookingsToo() {
        UUID roomId = room();
        String id = create(roomId, at(10), at(11));
        mvc.delete().uri("/bookings/{id}", id).exchange();

        assertThat(list("roomId=" + roomId)).containsExactly(id);
    }

    @Test
    void rejectsListFilterOfWrongType() {
        assertThat(mvc.get().uri("/bookings?from=yesterday").exchange())
                .hasStatus(HttpStatus.BAD_REQUEST).hasContentType(PROBLEM_JSON);
    }

    @Test
    void updatesWritableFields() {
        UUID roomId = room();
        String id = create(roomId, at(10), at(11));

        MvcTestResult result = put(id, update(roomId, at(12), at(13), 7, null));

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().isLenientlyEqualTo("""
                {"id": "%s", "start": "%s", "end": "%s", "expectedAttendees": 7, "status": "CONFIRMED"}
                """.formatted(id, at(12), at(13)));
        assertThat(mvc.get().uri("/bookings/{id}", id).exchange())
                .bodyJson().extractingPath("$.expectedAttendees").isEqualTo(7);
    }

    @Test
    void rejectsUpdateWithDifferentRoom() {
        UUID roomId = room();
        String id = create(roomId, at(10), at(11));

        MvcTestResult result = put(id, update(room(), at(10), at(11), 5, null));

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray().containsExactly("roomId");
    }

    @Test
    void rejectsInvalidFieldsOnUpdate() {
        UUID roomId = room();
        String id = create(roomId, at(10), at(11));

        MvcTestResult result = put(id, update(roomId, at(10), at(11), 0, "CHECKED_IN"));

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray()
                .containsExactly("expectedAttendees", "status");
    }

    @Test
    void cancelsThroughPutIgnoringOtherFields() {
        String id = create(room(), at(10), at(11));

        MvcTestResult result = put(id, """
                {"status": "CANCELLED", "roomId": "%s"}
                """.formatted(UUID.randomUUID()));

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("CANCELLED");
    }

    @Test
    void deleteCancelsAndKeepsTheBooking() {
        String id = create(room(), at(10), at(11));

        assertThat(mvc.delete().uri("/bookings/{id}", id).exchange()).hasStatus(HttpStatus.NO_CONTENT);

        MvcTestResult result = mvc.get().uri("/bookings/{id}", id).exchange();
        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("CANCELLED");
    }

    @Test
    void rejectsChangesToCancelledBooking() {
        UUID roomId = room();
        String id = create(roomId, at(10), at(11));
        mvc.delete().uri("/bookings/{id}", id).exchange();

        MvcTestResult again = mvc.delete().uri("/bookings/{id}", id).exchange();
        MvcTestResult update = put(id, update(roomId, at(10), at(11), 5, null));

        for (MvcTestResult result : List.of(again, update)) {
            assertThat(result).hasStatus(HttpStatus.CONFLICT).hasContentType(PROBLEM_JSON);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("ILLEGAL_STATUS_TRANSITION");
        }
    }

    @Test
    void rejectsChangeToConfirmedBookingInDeletedRoom() {
        UUID roomId = room();
        String id = create(roomId, at(10), at(11));
        jdbc.sql("UPDATE room_replica SET deleted = true WHERE id = ?").param(roomId).update();

        MvcTestResult result = put(id, update(roomId, at(10), at(11), 5, null));

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("UNKNOWN_ROOM");
        assertThat(result).bodyJson().extractingPath("$.errors[*].field").asArray().containsExactly("roomId");
    }

    @Test
    void rejectsChangeToCancelledBookingInDeletedRoomWith409() {
        UUID roomId = room();
        String id = create(roomId, at(10), at(11));
        mvc.delete().uri("/bookings/{id}", id).exchange();
        jdbc.sql("UPDATE room_replica SET deleted = true WHERE id = ?").param(roomId).update();

        MvcTestResult result = put(id, update(roomId, at(10), at(11), 5, null));

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("ILLEGAL_STATUS_TRANSITION");
    }

    @Test
    void returns404WhenCancellingUnknownBooking() {
        assertThat(mvc.delete().uri("/bookings/{id}", UUID.randomUUID()).exchange())
                .hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void documentsEveryEndpointInOpenApi() {
        MvcTestResult result = mvc.get().uri("/v3/api-docs").exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.paths['/bookings']").asMap().containsKeys("get", "post");
        assertThat(result).bodyJson().extractingPath("$.paths['/bookings/{id}']").asMap()
                .containsKeys("get", "put", "delete");
    }

    static Clock clock() {
        return Clock.fixed(NOW, ZoneOffset.UTC);
    }

    private UUID room() {
        return room(false);
    }

    private UUID room(boolean deleted) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO room_replica (id, building_id, name, capacity, type, deleted, updated_at)
                VALUES (?, ?, ?, 100, 'MEETING', ?, now())
                """).params(id, UUID.randomUUID(), "Room " + id, deleted).update();
        return id;
    }

    private String create(UUID roomId, Instant start, Instant end) {
        MvcTestResult result = post(body(roomId, start, end, 5));
        assertThat(result).hasStatus(HttpStatus.CREATED);
        return JsonPath.read(content(result), "$.id");
    }

    private List<String> list(String query) {
        MvcTestResult result = mvc.get().uri("/bookings?" + query).exchange();
        assertThat(result).hasStatusOk();
        return JsonPath.read(content(result), "$[*].id");
    }

    private MvcTestResult post(String json) {
        return mvc.post().uri("/bookings").contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }

    private MvcTestResult put(String id, String json) {
        return mvc.put().uri("/bookings/{id}", id).contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }

    private static String content(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString();
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Instant at(int hour) {
        return BASE.plus(Duration.ofHours(hour));
    }

    private static String body(UUID roomId, Instant start, Instant end, int attendees) {
        return body(roomId, start.toString(), end.toString(), attendees);
    }

    private static String body(UUID roomId, String start, String end, int attendees) {
        return """
                {"roomId": "%s", "organizer": "ada.lovelace@campus.example", "title": "Lecture",
                 "start": "%s", "end": "%s", "expectedAttendees": %d}
                """.formatted(roomId, start, end, attendees);
    }

    private static String update(UUID roomId, Instant start, Instant end, int attendees, String status) {
        return """
                {"roomId": "%s", "organizer": "ada.lovelace@campus.example", "title": "Lecture",
                 "start": "%s", "end": "%s", "expectedAttendees": %d, "status": %s}
                """.formatted(roomId, start, end, attendees, status == null ? "null" : "\"" + status + "\"");
    }
}

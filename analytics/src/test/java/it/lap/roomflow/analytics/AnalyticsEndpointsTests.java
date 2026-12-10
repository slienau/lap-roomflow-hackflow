package it.lap.roomflow.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;

@Import({
        TestcontainersConfiguration.class,
        AnalyticsEndpointsTests.FixedClockConfig.class,
        AnalyticsEndpointsTests.FailingController.class
})
@SpringBootTest(properties = {
        "roomflow.analytics.campus-timezone=Europe/Berlin",
        "roomflow.analytics.simulator-interval=PT5S"
})
class AnalyticsEndpointsTests {

    private static final Instant FIXED_NOW = Instant.parse("2026-04-17T10:00:00Z");

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClockConfig {

        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        }
    }

    /** Stands in for a bug: no real endpoint fails on demand. */
    @RestController
    static class FailingController {

        @GetMapping("/test/failure")
        String fail() {
            throw new IllegalStateException("internal detail that must not reach the client");
        }

        /** Nothing in analytics throws this on purpose, so it is a bug too, not a client error. */
        @GetMapping("/test/illegal-argument")
        String failWithIllegalArgument() {
            throw new IllegalArgumentException("internal detail that must not reach the client");
        }
    }

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcClient jdbc;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        jdbc.sql("TRUNCATE TABLE room, booking, room_current_occupancy, occupancy_reading, processed_event")
                .update();
    }

    @Test
    void kpisWithoutAndWithBuildingFilter() throws Exception {
        UUID b1 = UUID.fromString("11111111-1111-4111-8111-111111111111");
        UUID b2 = UUID.fromString("22222222-2222-4222-8222-222222222222");
        UUID unknownBuilding = UUID.fromString("99999999-9999-4999-8999-999999999999");

        UUID r1 = UUID.fromString("00000000-0000-4000-a000-000000000001");
        UUID r2 = UUID.fromString("00000000-0000-4000-a000-000000000002");
        UUID rDeleted = UUID.fromString("00000000-0000-4000-a000-000000000003");
        UUID r3 = UUID.fromString("00000000-0000-4000-a000-000000000004");

        insertRoom(r1, b1, "A-101", 30, false);
        insertRoom(r2, b1, "A-102", 20, false);
        insertRoom(rDeleted, b1, "A-999", 10, true);
        insertRoom(r3, b2, "B-101", 40, false);

        // b1 bookings: 2 today (non-cancelled, non-deleted); 7d resolved = 3 CHECKED_IN + 1 NO_SHOW -> 0.25
        insertBooking(r1, Instant.parse("2026-04-17T09:00:00Z"), "CONFIRMED");
        // 2026-04-16T22:30Z is 2026-04-17T00:30+02:00 in Europe/Berlin -> today
        insertBooking(r1, Instant.parse("2026-04-16T22:30:00Z"), "CHECKED_IN");
        // 2026-04-16T21:30Z is 2026-04-16T23:30+02:00 in Europe/Berlin -> yesterday (not today, inside 7d)
        insertBooking(r1, Instant.parse("2026-04-16T21:30:00Z"), "NO_SHOW");
        insertBooking(r2, Instant.parse("2026-04-17T11:00:00Z"), "CANCELLED");
        insertBooking(r2, Instant.parse("2026-04-14T10:00:00Z"), "CHECKED_IN");
        insertBooking(r2, Instant.parse("2026-04-12T10:00:00Z"), "CHECKED_IN");
        // Outside 7-day window (< 2026-04-10T10:00:00Z)
        insertBooking(r2, Instant.parse("2026-04-10T09:59:59Z"), "NO_SHOW");
        // Deleted room booking excluded from all KPIs
        insertBooking(rDeleted, Instant.parse("2026-04-17T08:00:00Z"), "NO_SHOW");

        // b2 bookings: 1 today CONFIRMED, 0 resolved in 7d -> noShowRate7d = null
        insertBooking(r3, Instant.parse("2026-04-17T12:00:00Z"), "CONFIRMED");

        // Current occupancy (fresh cutoff = FIXED_NOW - 15s = 09:59:45Z; strictly younger required)
        insertCurrentOccupancy(r1, 5, Instant.parse("2026-04-17T09:59:50Z"));
        insertCurrentOccupancy(r2, 2, Instant.parse("2026-04-17T09:59:45Z"));
        insertCurrentOccupancy(rDeleted, 3, Instant.parse("2026-04-17T09:59:55Z"));
        insertCurrentOccupancy(r3, 0, Instant.parse("2026-04-17T09:59:58Z"));

        // All buildings
        mockMvc.perform(get("/analytics/kpis"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.rooms").value(3))
                .andExpect(jsonPath("$.bookingsToday").value(3))
                .andExpect(jsonPath("$.roomsOccupiedNow").value(1))
                .andExpect(jsonPath("$.noShowRate7d").value(0.25));

        // Building b1
        mockMvc.perform(get("/analytics/kpis").param("buildingId", b1.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rooms").value(2))
                .andExpect(jsonPath("$.bookingsToday").value(2))
                .andExpect(jsonPath("$.roomsOccupiedNow").value(1))
                .andExpect(jsonPath("$.noShowRate7d").value(0.25));

        // Building b2 (no resolved bookings -> noShowRate7d is JSON null)
        mockMvc.perform(get("/analytics/kpis").param("buildingId", b2.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rooms").value(1))
                .andExpect(jsonPath("$.bookingsToday").value(1))
                .andExpect(jsonPath("$.roomsOccupiedNow").value(0))
                .andExpect(jsonPath("$.noShowRate7d").value(nullValue()));

        // Unknown buildingId -> zeros + null rate
        mockMvc.perform(get("/analytics/kpis").param("buildingId", unknownBuilding.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rooms").value(0))
                .andExpect(jsonPath("$.bookingsToday").value(0))
                .andExpect(jsonPath("$.roomsOccupiedNow").value(0))
                .andExpect(jsonPath("$.noShowRate7d").value(nullValue()));
    }

    @Test
    void occupancyWithoutAndWithBuildingFilter() throws Exception {
        UUID b1 = UUID.fromString("11111111-1111-4111-8111-111111111111");
        UUID b2 = UUID.fromString("22222222-2222-4222-8222-222222222222");
        UUID unknownBuilding = UUID.fromString("99999999-9999-4999-8999-999999999999");

        UUID r1 = UUID.fromString("00000000-0000-4000-a000-000000000011");
        UUID r2 = UUID.fromString("00000000-0000-4000-a000-000000000012");
        UUID rDeleted = UUID.fromString("00000000-0000-4000-a000-000000000013");
        UUID r3 = UUID.fromString("00000000-0000-4000-a000-000000000014");

        insertRoom(r1, b1, "B-201", 30, false);
        insertRoom(r2, b1, "A-101", 20, false);
        insertRoom(rDeleted, b1, "A-000", 10, true);
        insertRoom(r3, b2, "C-301", 40, false);

        insertCurrentOccupancy(r1, 12, Instant.parse("2026-04-17T09:59:50Z"));
        insertCurrentOccupancy(rDeleted, 4, Instant.parse("2026-04-17T09:59:55Z"));
        insertCurrentOccupancy(r3, 0, Instant.parse("2026-04-17T09:59:58Z"));

        // Unfiltered: ordered by roomName (A-101, B-201, C-301), deleted excluded
        mockMvc.perform(get("/analytics/occupancy"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].roomId").value(r2.toString()))
                .andExpect(jsonPath("$[0].roomName").value("A-101"))
                .andExpect(jsonPath("$[0].buildingId").value(b1.toString()))
                .andExpect(jsonPath("$[0].capacity").value(20))
                .andExpect(jsonPath("$[0].peopleCount").value(0))
                .andExpect(jsonPath("$[0].occupancyRatio").value(0.0))
                .andExpect(jsonPath("$[0].readingAt").value(nullValue()))
                .andExpect(jsonPath("$[1].roomId").value(r1.toString()))
                .andExpect(jsonPath("$[1].roomName").value("B-201"))
                .andExpect(jsonPath("$[1].peopleCount").value(12))
                .andExpect(jsonPath("$[1].occupancyRatio").value(0.4))
                .andExpect(jsonPath("$[1].readingAt").value("2026-04-17T09:59:50Z"))
                .andExpect(jsonPath("$[2].roomId").value(r3.toString()))
                .andExpect(jsonPath("$[2].roomName").value("C-301"))
                .andExpect(jsonPath("$[2].peopleCount").value(0))
                .andExpect(jsonPath("$[2].occupancyRatio").value(0.0))
                .andExpect(jsonPath("$[2].readingAt").value("2026-04-17T09:59:58Z"));

        // Filtered by b1
        mockMvc.perform(get("/analytics/occupancy").param("buildingId", b1.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].roomName").value("A-101"))
                .andExpect(jsonPath("$[1].roomName").value("B-201"));

        // Unknown building -> empty array
        mockMvc.perform(get("/analytics/occupancy").param("buildingId", unknownBuilding.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void invalidBuildingIdReturnsProblemDetail400() throws Exception {
        mockMvc.perform(get("/analytics/kpis").param("buildingId", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.instance").value("/analytics/kpis"))
                .andExpect(jsonPath("$.errors[0].field").value("buildingId"));

        mockMvc.perform(get("/analytics/occupancy").param("buildingId", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.instance").value("/analytics/occupancy"))
                .andExpect(jsonPath("$.errors[0].field").value("buildingId"));
    }

    @Test
    void unknownPathReturnsProblemDetail404() throws Exception {
        mockMvc.perform(get("/analytics/unknown"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Not Found"))
                .andExpect(jsonPath("$.detail").isNotEmpty())
                .andExpect(jsonPath("$.instance").value("/analytics/unknown"));
    }

    @Test
    void wrongMethodReturnsProblemDetail405() throws Exception {
        mockMvc.perform(post("/analytics/kpis"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", "GET"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(405))
                .andExpect(jsonPath("$.title").value("Method Not Allowed"))
                .andExpect(jsonPath("$.detail").isNotEmpty())
                .andExpect(jsonPath("$.instance").value("/analytics/kpis"));

        mockMvc.perform(post("/analytics/stream"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(405))
                .andExpect(jsonPath("$.instance").value("/analytics/stream"));
    }

    @Test
    void unexpectedErrorReturnsProblemDetail500WithoutInternals() throws Exception {
        mockMvc.perform(get("/test/failure"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.title").value("Internal Server Error"))
                .andExpect(jsonPath("$.detail").value("Unexpected error"))
                .andExpect(jsonPath("$.instance").value("/test/failure"));
    }

    @Test
    void illegalArgumentFromABugReturns500NotTheExceptionMessage() throws Exception {
        mockMvc.perform(get("/test/illegal-argument"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Unexpected error"))
                .andExpect(jsonPath("$.instance").value("/test/illegal-argument"));
    }

    @Test
    void openApiSpecDocumentsBothEndpoints() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.paths['/analytics/kpis'].get").exists())
                .andExpect(jsonPath("$.paths['/analytics/occupancy'].get").exists());
    }

    /** errors is a top-level member the ProblemDetail schema does not show; the examples do. */
    @Test
    void openApiSpecDocumentsEveryErrorResponseWithAnExample() throws Exception {
        String spec = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        List<Map<String, Map<String, Object>>> responsesPerOperation = JsonPath.read(spec, "$.paths.*.*.responses");
        List<Map<String, Object>> errorResponses = responsesPerOperation.stream()
                .flatMap(responses -> responses.entrySet().stream())
                .filter(response -> response.getKey().startsWith("4"))
                .map(Map.Entry::getValue)
                .toList();
        assertThat(errorResponses).isNotEmpty().allSatisfy(response -> {
            Map<String, Object> problem = JsonPath.read(response, "$.content['application/problem+json']");
            assertThat(problem.keySet()).contains("schema").containsAnyOf("example", "examples");
        });
    }

    @Test
    void bothEndpointsRespondUnder200MsWithSeedScaleData() throws Exception {
        seedScaleDataset();

        // Warm up once before timing
        mockMvc.perform(get("/analytics/kpis")).andExpect(status().isOk());
        mockMvc.perform(get("/analytics/occupancy")).andExpect(status().isOk());

        long kpisStartNanos = System.nanoTime();
        mockMvc.perform(get("/analytics/kpis"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rooms").value(30));
        long kpisElapsedMs = (System.nanoTime() - kpisStartNanos) / 1_000_000;

        long occStartNanos = System.nanoTime();
        mockMvc.perform(get("/analytics/occupancy"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(30)));
        long occElapsedMs = (System.nanoTime() - occStartNanos) / 1_000_000;

        assertThat(kpisElapsedMs).isLessThan(200);
        assertThat(occElapsedMs).isLessThan(200);
    }

    private void insertRoom(UUID id, UUID buildingId, String name, int capacity, boolean deleted) {
        jdbc.sql("""
                INSERT INTO room (id, building_id, name, capacity, deleted, updated_at)
                VALUES (:id, :buildingId, :name, :capacity, :deleted, :updatedAt)
                """)
                .param("id", id)
                .param("buildingId", buildingId)
                .param("name", name)
                .param("capacity", capacity)
                .param("deleted", deleted)
                .param("updatedAt", OffsetDateTime.ofInstant(FIXED_NOW, ZoneOffset.UTC))
                .update();
    }

    private void insertBooking(UUID roomId, Instant startAt, String status) {
        OffsetDateTime start = OffsetDateTime.ofInstant(startAt, ZoneOffset.UTC);
        jdbc.sql("""
                INSERT INTO booking (id, room_id, start_at, end_at, status, created_at, updated_at)
                VALUES (:id, :roomId, :startAt, :endAt, :status, :createdAt, :updatedAt)
                """)
                .param("id", UUID.randomUUID())
                .param("roomId", roomId)
                .param("startAt", start)
                .param("endAt", start.plusHours(1))
                .param("status", status)
                .param("createdAt", start.minusHours(2))
                .param("updatedAt", start)
                .update();
    }

    private void insertCurrentOccupancy(UUID roomId, int peopleCount, Instant measuredAt) {
        jdbc.sql("""
                INSERT INTO room_current_occupancy (room_id, people_count, measured_at)
                VALUES (:roomId, :peopleCount, :measuredAt)
                """)
                .param("roomId", roomId)
                .param("peopleCount", peopleCount)
                .param("measuredAt", OffsetDateTime.ofInstant(measuredAt, ZoneOffset.UTC))
                .update();
    }

    private void seedScaleDataset() {
        jdbc.sql("""
                INSERT INTO room (id, building_id, name, capacity, deleted, updated_at)
                SELECT gen_random_uuid(),
                       ('11111111-1111-4111-8111-11111111110' || (i % 3))::uuid,
                       'Room-' || LPAD(i::text, 2, '0'),
                       20 + (i % 40),
                       FALSE,
                       :now
                FROM generate_series(1, 30) AS i
                """)
                .param("now", OffsetDateTime.ofInstant(FIXED_NOW, ZoneOffset.UTC))
                .update();

        jdbc.sql("""
                WITH rooms AS (
                    SELECT id, ROW_NUMBER() OVER () AS rn FROM room
                )
                INSERT INTO booking (id, room_id, start_at, end_at, status, created_at, updated_at)
                SELECT gen_random_uuid(),
                       r.id,
                       :now - (b || ' hours')::interval,
                       :now - (b || ' hours')::interval + interval '1 hour',
                       CASE (b % 4)
                           WHEN 0 THEN 'CHECKED_IN'
                           WHEN 1 THEN 'NO_SHOW'
                           WHEN 2 THEN 'CONFIRMED'
                           ELSE 'CANCELLED'
                       END,
                       :now - ((b + 2) || ' hours')::interval,
                       :now
                FROM generate_series(1, 300) AS b
                JOIN rooms r ON r.rn = ((b - 1) % 30) + 1
                """)
                .param("now", OffsetDateTime.ofInstant(FIXED_NOW, ZoneOffset.UTC))
                .update();

        jdbc.sql("""
                INSERT INTO room_current_occupancy (room_id, people_count, measured_at)
                SELECT id, 8, :now - interval '4 seconds'
                FROM room
                """)
                .param("now", OffsetDateTime.ofInstant(FIXED_NOW, ZoneOffset.UTC))
                .update();

        jdbc.sql("""
                WITH rooms AS (
                    SELECT id, ROW_NUMBER() OVER () AS rn FROM room
                )
                INSERT INTO occupancy_reading (event_id, room_id, measured_at, occupied_seconds)
                SELECT gen_random_uuid(),
                       r.id,
                       :now - ((s * 5) || ' seconds')::interval,
                       5
                FROM generate_series(1, 5000) AS s
                JOIN rooms r ON r.rn = ((s - 1) % 30) + 1
                """)
                .param("now", OffsetDateTime.ofInstant(FIXED_NOW, ZoneOffset.UTC))
                .update();
    }
}

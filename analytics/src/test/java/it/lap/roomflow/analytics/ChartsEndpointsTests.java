package it.lap.roomflow.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@Import({ TestcontainersConfiguration.class, ChartsEndpointsTests.FixedClockConfig.class })
@SpringBootTest(properties = {
        "roomflow.analytics.campus-timezone=Europe/Berlin",
        "roomflow.analytics.simulator-interval=PT5S"
})
class ChartsEndpointsTests {

    private static final Instant FIXED_NOW = Instant.parse("2026-04-17T10:00:00Z");

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClockConfig {

        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        }
    }

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        jdbc.sql("TRUNCATE TABLE room, booking, room_current_occupancy, occupancy_reading, processed_event")
                .update();
    }

    @Test
    void bookingsPerDayHonoursTimezoneZeroFillsAndIncludesCancelledAndDeletedRooms() throws Exception {
        UUID b1 = UUID.fromString("11111111-1111-4111-8111-111111111111");
        UUID b2 = UUID.fromString("22222222-2222-4222-8222-222222222222");
        UUID unknownBuilding = UUID.fromString("99999999-9999-4999-8999-999999999999");

        UUID r1 = UUID.fromString("00000000-0000-4000-a000-000000000001");
        UUID rDeleted = UUID.fromString("00000000-0000-4000-a000-000000000002");
        UUID r2 = UUID.fromString("00000000-0000-4000-a000-000000000003");

        insertRoom(r1, b1, "A-101", 30, false);
        insertRoom(rDeleted, b1, "A-999", 10, true);
        insertRoom(r2, b2, "B-101", 20, false);

        // 2026-04-15 in Europe/Berlin (UTC+2): 1 booking on r2
        insertBookingCreatedAt(r2, Instant.parse("2026-04-15T12:00:00Z"), "CONFIRMED");
        // 2026-04-16 in Europe/Berlin: intentionally 0 bookings (verifies zero-fill)
        // 2026-04-17 in Europe/Berlin: 2026-04-16T22:30Z is 2026-04-17T00:30+02:00
        insertBookingCreatedAt(r1, Instant.parse("2026-04-16T22:30:00Z"), "CONFIRMED");
        // Cancelled booking still counts in bookings-per-day
        insertBookingCreatedAt(r1, Instant.parse("2026-04-17T08:00:00Z"), "CANCELLED");
        // Deleted room booking still counts in bookings-per-day
        insertBookingCreatedAt(rDeleted, Instant.parse("2026-04-17T09:00:00Z"), "CHECKED_IN");

        // All buildings, days=3 -> [2026-04-15: 1, 2026-04-16: 0, 2026-04-17: 3]
        mockMvc.perform(get("/analytics/bookings-per-day").param("days", "3"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].date").value("2026-04-15"))
                .andExpect(jsonPath("$[0].count").value(1))
                .andExpect(jsonPath("$[1].date").value("2026-04-16"))
                .andExpect(jsonPath("$[1].count").value(0))
                .andExpect(jsonPath("$[2].date").value("2026-04-17"))
                .andExpect(jsonPath("$[2].count").value(3));

        // Filter by b1 -> [2026-04-15: 0, 2026-04-16: 0, 2026-04-17: 3]
        mockMvc.perform(get("/analytics/bookings-per-day")
                        .param("days", "3")
                        .param("buildingId", b1.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].count").value(0))
                .andExpect(jsonPath("$[1].count").value(0))
                .andExpect(jsonPath("$[2].count").value(3));

        // Unknown buildingId -> 3 zero-filled entries
        mockMvc.perform(get("/analytics/bookings-per-day")
                        .param("days", "3")
                        .param("buildingId", unknownBuilding.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].count").value(0))
                .andExpect(jsonPath("$[1].count").value(0))
                .andExpect(jsonPath("$[2].count").value(0));
    }

    @Test
    void bookedVsUsedComputesOverlapHoursAndExcludesDeletedRooms() throws Exception {
        UUID b1 = UUID.fromString("11111111-1111-4111-8111-111111111111");
        UUID b2 = UUID.fromString("22222222-2222-4222-8222-222222222222");

        UUID r1 = UUID.fromString("00000000-0000-4000-a000-000000000011");
        UUID r2 = UUID.fromString("00000000-0000-4000-a000-000000000012");
        UUID rDeleted = UUID.fromString("00000000-0000-4000-a000-000000000013");

        insertRoom(r1, b1, "A-101", 30, false);
        insertRoom(r2, b2, "B-201", 20, false);
        insertRoom(rDeleted, b1, "A-999", 10, true);

        // Window for days=7: [2026-04-10T10:00:00Z, 2026-04-17T10:00:00Z)
        // Booking straddling windowStart: [09:00, 11:00) on Apr 10 -> 1.0h inside window
        insertBooking(r1, Instant.parse("2026-04-10T09:00:00Z"), Instant.parse("2026-04-10T11:00:00Z"), "CONFIRMED");
        // Booking straddling FIXED_NOW: [09:30, 10:30) on Apr 17 -> 0.5h inside window
        insertBooking(r1, Instant.parse("2026-04-17T09:30:00Z"), Instant.parse("2026-04-17T10:30:00Z"), "CHECKED_IN");
        // Cancelled booking excluded
        insertBooking(r1, Instant.parse("2026-04-16T10:00:00Z"), Instant.parse("2026-04-16T12:00:00Z"), "CANCELLED");
        // Deleted room excluded
        insertBooking(rDeleted, Instant.parse("2026-04-16T10:00:00Z"), Instant.parse("2026-04-16T12:00:00Z"), "CONFIRMED");

        // Occupied readings on r1: 1800s (0.5h) inside window, 3600s before windowStart (excluded)
        insertReading(r1, Instant.parse("2026-04-17T09:00:00Z"), 1800);
        insertReading(r1, Instant.parse("2026-04-10T09:59:59Z"), 3600);
        // r2 has 0 bookings, 900s (0.25h) used
        insertReading(r2, Instant.parse("2026-04-15T12:00:00Z"), 900);

        mockMvc.perform(get("/analytics/booked-vs-used").param("days", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].roomId").value(r1.toString()))
                .andExpect(jsonPath("$[0].roomName").value("A-101"))
                .andExpect(jsonPath("$[0].bookedHours").value(1.5))
                .andExpect(jsonPath("$[0].usedHours").value(0.5))
                .andExpect(jsonPath("$[1].roomId").value(r2.toString()))
                .andExpect(jsonPath("$[1].bookedHours").value(0.0))
                .andExpect(jsonPath("$[1].usedHours").value(0.25));

        mockMvc.perform(get("/analytics/booked-vs-used")
                        .param("days", "7")
                        .param("buildingId", b1.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].roomId").value(r1.toString()));
    }

    @Test
    void topRoomsOrdersByBookingCountThenBookedHoursAndComputesUtilisation() throws Exception {
        UUID b1 = UUID.fromString("11111111-1111-4111-8111-111111111111");
        UUID b2 = UUID.fromString("22222222-2222-4222-8222-222222222222");

        UUID rLowCount = UUID.fromString("00000000-0000-4000-a000-000000000021");
        UUID rTieShorter = UUID.fromString("00000000-0000-4000-a000-000000000022");
        UUID rTieLonger = UUID.fromString("00000000-0000-4000-a000-000000000023");
        UUID rNoBookings = UUID.fromString("00000000-0000-4000-a000-000000000024");
        UUID rDeleted = UUID.fromString("00000000-0000-4000-a000-000000000025");

        insertRoom(rLowCount, b1, "C-101", 20, false);
        insertRoom(rTieShorter, b1, "A-101", 20, false);
        insertRoom(rTieLonger, b1, "B-101", 20, false);
        insertRoom(rNoBookings, b2, "D-101", 20, false);
        insertRoom(rDeleted, b1, "Z-999", 20, true);

        // rTieLonger: 2 bookings, 3.0 booked hours total; 2700s inside booking -> utilisation 0.25
        insertBooking(rTieLonger, Instant.parse("2026-04-16T08:00:00Z"), Instant.parse("2026-04-16T10:00:00Z"), "CHECKED_IN");
        insertBooking(rTieLonger, Instant.parse("2026-04-17T08:00:00Z"), Instant.parse("2026-04-17T09:00:00Z"), "CONFIRMED");
        // Reading inside booking (2700s of 10800s = 0.25)
        insertReading(rTieLonger, Instant.parse("2026-04-16T08:30:00Z"), 2700);
        // Unbooked walk-in reading outside any booking (must NOT count toward utilisation)
        insertReading(rTieLonger, Instant.parse("2026-04-16T15:00:00Z"), 3600);

        // rTieShorter: 2 bookings, 2.0 booked hours total; reading inside a CANCELLED booking must NOT count
        insertBooking(rTieShorter, Instant.parse("2026-04-16T10:00:00Z"), Instant.parse("2026-04-16T11:00:00Z"), "CONFIRMED");
        insertBooking(rTieShorter, Instant.parse("2026-04-17T07:00:00Z"), Instant.parse("2026-04-17T08:00:00Z"), "CONFIRMED");
        insertBooking(rTieShorter, Instant.parse("2026-04-15T10:00:00Z"), Instant.parse("2026-04-15T12:00:00Z"), "CANCELLED");
        insertReading(rTieShorter, Instant.parse("2026-04-15T11:00:00Z"), 1800);

        // rLowCount: 1 booking (1.0h)
        insertBooking(rLowCount, Instant.parse("2026-04-16T12:00:00Z"), Instant.parse("2026-04-16T13:00:00Z"), "CONFIRMED");

        // rDeleted: 5 bookings -> excluded
        for (int i = 0; i < 5; i++) {
            insertBooking(rDeleted, Instant.parse("2026-04-16T0" + i + ":00:00Z"),
                    Instant.parse("2026-04-16T0" + (i + 1) + ":00:00Z"), "CONFIRMED");
        }

        // Top 3 overall: rTieLonger, rTieShorter, rLowCount
        mockMvc.perform(get("/analytics/top-rooms").param("days", "7").param("limit", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].roomId").value(rTieLonger.toString()))
                .andExpect(jsonPath("$[0].bookingCount").value(2))
                .andExpect(jsonPath("$[0].bookedHours").value(3.0))
                .andExpect(jsonPath("$[0].utilisation").value(0.25))
                .andExpect(jsonPath("$[1].roomId").value(rTieShorter.toString()))
                .andExpect(jsonPath("$[1].bookingCount").value(2))
                .andExpect(jsonPath("$[1].bookedHours").value(2.0))
                .andExpect(jsonPath("$[1].utilisation").value(0.0))
                .andExpect(jsonPath("$[2].roomId").value(rLowCount.toString()))
                .andExpect(jsonPath("$[2].bookingCount").value(1));

        // Building b2: rNoBookings -> bookedHours=0.0, utilisation=null
        mockMvc.perform(get("/analytics/top-rooms")
                        .param("days", "7")
                        .param("limit", "5")
                        .param("buildingId", b2.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].roomId").value(rNoBookings.toString()))
                .andExpect(jsonPath("$[0].bookingCount").value(0))
                .andExpect(jsonPath("$[0].bookedHours").value(0.0))
                .andExpect(jsonPath("$[0].utilisation").value(nullValue()));
    }

    @Test
    void readingsProcessedBeforeBookingCreatedStillCountTowardUtilisation() throws Exception {
        UUID buildingId = UUID.randomUUID();
        UUID roomId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        String sensorEvent = """
                {
                  "eventId": "%s",
                  "eventType": "SENSOR_READING",
                  "timestamp": "2026-04-17T08:30:00Z",
                  "roomId": "%s",
                  "peopleCount": 5
                }
                """.formatted(UUID.randomUUID(), roomId);

        // 1. Publish sensor reading FIRST (before room or booking exists)
        kafkaTemplate.send("sensors.occupancy", roomId.toString(), sensorEvent);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            long readingCount = jdbc.sql("SELECT COUNT(*) FROM occupancy_reading WHERE room_id = :roomId")
                    .param("roomId", roomId)
                    .query(Long.class)
                    .single();
            assertThat(readingCount).isEqualTo(1);
        });

        // 2. Now publish ROOM_CREATED and BOOKING_CREATED covering 08:00Z..09:00Z
        String roomEvent = """
                {
                  "eventId": "%s",
                  "eventType": "ROOM_CREATED",
                  "timestamp": "2026-04-17T07:50:00Z",
                  "room": {
                    "id": "%s",
                    "buildingId": "%s",
                    "name": "Out-Of-Order-Room",
                    "capacity": 20,
                    "type": "MEETING",
                    "equipment": []
                  }
                }
                """.formatted(UUID.randomUUID(), roomId, buildingId);

        String bookingEvent = """
                {
                  "eventId": "%s",
                  "eventType": "BOOKING_CREATED",
                  "timestamp": "2026-04-17T07:55:00Z",
                  "booking": {
                    "id": "%s",
                    "roomId": "%s",
                    "organizer": "ada@campus.example",
                    "title": "Design Review",
                    "start": "2026-04-17T08:00:00Z",
                    "end": "2026-04-17T09:00:00Z",
                    "expectedAttendees": 5,
                    "status": "CONFIRMED",
                    "createdAt": "2026-04-17T07:55:00Z"
                  }
                }
                """.formatted(UUID.randomUUID(), bookingId, roomId);

        kafkaTemplate.send("catalog.rooms", roomId.toString(), roomEvent);
        kafkaTemplate.send("bookings.events", roomId.toString(), bookingEvent);

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            long roomCount = jdbc.sql("SELECT COUNT(*) FROM room WHERE id = :roomId")
                    .param("roomId", roomId)
                    .query(Long.class)
                    .single();
            long bookingCount = jdbc.sql("SELECT COUNT(*) FROM booking WHERE id = :bookingId")
                    .param("bookingId", bookingId)
                    .query(Long.class)
                    .single();
            assertThat(roomCount).isEqualTo(1);
            assertThat(bookingCount).isEqualTo(1);
        });

        // 3. Query-time utilisation must include that earlier 5s occupied reading over 3600s booked time
        mockMvc.perform(get("/analytics/top-rooms").param("days", "7").param("limit", "5")
                        .param("buildingId", buildingId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].roomId").value(roomId.toString()))
                .andExpect(jsonPath("$[0].bookingCount").value(1))
                .andExpect(jsonPath("$[0].bookedHours").value(1.0))
                .andExpect(jsonPath("$[0].utilisation").value(5.0 / 3600.0));
    }

    @Test
    void invalidQueryParametersReturnProblemDetail400() throws Exception {
        mockMvc.perform(get("/analytics/bookings-per-day").param("days", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors[0].field").value("days"))
                .andExpect(jsonPath("$.errors[0].message").isNotEmpty());

        mockMvc.perform(get("/analytics/booked-vs-used").param("days", "366"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors[0].field").value("days"))
                .andExpect(jsonPath("$.errors[0].message").isNotEmpty());

        mockMvc.perform(get("/analytics/top-rooms").param("limit", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors[0].field").value("limit"))
                .andExpect(jsonPath("$.errors[0].message").isNotEmpty());

        mockMvc.perform(get("/analytics/top-rooms").param("limit", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors[0].field").value("limit"))
                .andExpect(jsonPath("$.errors[0].message").isNotEmpty());

        mockMvc.perform(get("/analytics/booked-vs-used").param("buildingId", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors[0].field").value("buildingId"));
    }

    @Test
    void openApiSpecDocumentsAllThreeChartEndpoints() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.paths['/analytics/bookings-per-day'].get").exists())
                .andExpect(jsonPath("$.paths['/analytics/booked-vs-used'].get").exists())
                .andExpect(jsonPath("$.paths['/analytics/top-rooms'].get").exists());
    }

    @Test
    void allThreeEndpointsRespondUnder200MsWithSeedScaleData() throws Exception {
        seedScaleDataset();

        // Warm up once before timing
        mockMvc.perform(get("/analytics/bookings-per-day").param("days", "14")).andExpect(status().isOk());
        mockMvc.perform(get("/analytics/booked-vs-used").param("days", "7")).andExpect(status().isOk());
        mockMvc.perform(get("/analytics/top-rooms").param("days", "7").param("limit", "5")).andExpect(status().isOk());

        long bpdStart = System.nanoTime();
        mockMvc.perform(get("/analytics/bookings-per-day").param("days", "14"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(14)));
        long bpdMs = (System.nanoTime() - bpdStart) / 1_000_000;

        long bvuStart = System.nanoTime();
        mockMvc.perform(get("/analytics/booked-vs-used").param("days", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(30)));
        long bvuMs = (System.nanoTime() - bvuStart) / 1_000_000;

        long topStart = System.nanoTime();
        mockMvc.perform(get("/analytics/top-rooms").param("days", "7").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(5)));
        long topMs = (System.nanoTime() - topStart) / 1_000_000;

        assertThat(bpdMs).isLessThan(200);
        assertThat(bvuMs).isLessThan(200);
        assertThat(topMs).isLessThan(200);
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

    private void insertBooking(UUID roomId, Instant startAt, Instant endAt, String status) {
        OffsetDateTime start = OffsetDateTime.ofInstant(startAt, ZoneOffset.UTC);
        OffsetDateTime end = OffsetDateTime.ofInstant(endAt, ZoneOffset.UTC);
        jdbc.sql("""
                INSERT INTO booking (id, room_id, start_at, end_at, status, created_at, updated_at)
                VALUES (:id, :roomId, :startAt, :endAt, :status, :createdAt, :updatedAt)
                """)
                .param("id", UUID.randomUUID())
                .param("roomId", roomId)
                .param("startAt", start)
                .param("endAt", end)
                .param("status", status)
                .param("createdAt", start.minusHours(2))
                .param("updatedAt", start)
                .update();
    }

    private void insertBookingCreatedAt(UUID roomId, Instant createdAt, String status) {
        OffsetDateTime created = OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC);
        jdbc.sql("""
                INSERT INTO booking (id, room_id, start_at, end_at, status, created_at, updated_at)
                VALUES (:id, :roomId, :startAt, :endAt, :status, :createdAt, :updatedAt)
                """)
                .param("id", UUID.randomUUID())
                .param("roomId", roomId)
                .param("startAt", created.plusHours(1))
                .param("endAt", created.plusHours(2))
                .param("status", status)
                .param("createdAt", created)
                .param("updatedAt", created)
                .update();
    }

    private void insertReading(UUID roomId, Instant measuredAt, int occupiedSeconds) {
        jdbc.sql("""
                INSERT INTO occupancy_reading (event_id, room_id, measured_at, occupied_seconds)
                VALUES (:eventId, :roomId, :measuredAt, :occupiedSeconds)
                """)
                .param("eventId", UUID.randomUUID())
                .param("roomId", roomId)
                .param("measuredAt", OffsetDateTime.ofInstant(measuredAt, ZoneOffset.UTC))
                .param("occupiedSeconds", occupiedSeconds)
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

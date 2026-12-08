package it.lap.roomflow.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@Import({ TestcontainersConfiguration.class, CatchUpAfterDowntimeTests.FixedClockConfig.class })
@SpringBootTest(properties = {
        "roomflow.analytics.campus-timezone=Europe/Berlin",
        "roomflow.analytics.simulator-interval=PT5S"
})
class CatchUpAfterDowntimeTests {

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

    @Autowired
    private KafkaListenerEndpointRegistry kafkaListenerEndpointRegistry;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        kafkaListenerEndpointRegistry.start();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(kafkaListenerEndpointRegistry.getListenerContainers())
                        .allMatch(MessageListenerContainer::isRunning));
        jdbc.sql("TRUNCATE TABLE room, booking, room_current_occupancy, occupancy_reading, processed_event")
                .update();
    }

    @AfterEach
    void tearDown() {
        kafkaListenerEndpointRegistry.start();
    }

    @Test
    void catchesUpMissedBookingsAndReadingsAfterDowntimeWithoutDuplicates() throws Exception {
        UUID buildingId = UUID.randomUUID();
        UUID roomId = UUID.randomUUID();

        // 1. Pre-downtime: publish room + first booking while consumers are active
        kafkaTemplate.send("catalog.rooms", roomId.toString(), roomCreatedJson(roomId, buildingId));
        kafkaTemplate.send("bookings.events", roomId.toString(),
                bookingCreatedJson(roomId, "2026-04-17T06:30:00Z", "2026-04-17T07:00:00Z", "2026-04-17T08:00:00Z"));

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                mockMvc.perform(get("/analytics/kpis").param("buildingId", buildingId.toString()))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.rooms").value(1))
                        .andExpect(jsonPath("$.bookingsToday").value(1))
                        .andExpect(jsonPath("$.roomsOccupiedNow").value(0)));

        // 2. Simulate analytics downtime by stopping all Kafka listener containers
        kafkaListenerEndpointRegistry.stop();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(kafkaListenerEndpointRegistry.getListenerContainers())
                        .noneMatch(MessageListenerContainer::isRunning));

        // 3. Publish 2 new bookings + 1 fresh sensor reading while analytics is down
        kafkaTemplate.send("bookings.events", roomId.toString(),
                bookingCreatedJson(roomId, "2026-04-17T08:00:00Z", "2026-04-17T08:00:00Z", "2026-04-17T09:00:00Z"));
        kafkaTemplate.send("bookings.events", roomId.toString(),
                bookingCreatedJson(roomId, "2026-04-17T08:30:00Z", "2026-04-17T09:00:00Z", "2026-04-17T10:00:00Z"));
        kafkaTemplate.send("sensors.occupancy", roomId.toString(),
                sensorReadingJson(roomId, "2026-04-17T09:59:55Z", 6));

        // Verify nothing was consumed while stopped
        mockMvc.perform(get("/analytics/kpis").param("buildingId", buildingId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bookingsToday").value(1))
                .andExpect(jsonPath("$.roomsOccupiedNow").value(0));

        // 4. Restart consumers and verify automatic catch-up from committed offsets
        kafkaListenerEndpointRegistry.start();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            mockMvc.perform(get("/analytics/kpis").param("buildingId", buildingId.toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.rooms").value(1))
                    .andExpect(jsonPath("$.bookingsToday").value(3))
                    .andExpect(jsonPath("$.roomsOccupiedNow").value(1));

            mockMvc.perform(get("/analytics/bookings-per-day")
                            .param("days", "1")
                            .param("buildingId", buildingId.toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", hasSize(1)))
                    .andExpect(jsonPath("$[0].date").value("2026-04-17"))
                    .andExpect(jsonPath("$[0].count").value(3));

            mockMvc.perform(get("/analytics/top-rooms")
                            .param("days", "7")
                            .param("limit", "5")
                            .param("buildingId", buildingId.toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", hasSize(1)))
                    .andExpect(jsonPath("$[0].bookingCount").value(3))
                    .andExpect(jsonPath("$[0].bookedHours").value(3.0))
                    .andExpect(jsonPath("$[0].utilisation").value(5.0 / 10800.0));
        });

        long processedCount = jdbc.sql("SELECT COUNT(*) FROM processed_event")
                .query(Long.class)
                .single();
        assertThat(processedCount).isEqualTo(5);
    }

    private static String roomCreatedJson(UUID roomId, UUID buildingId) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "ROOM_CREATED",
                  "timestamp": "2026-04-17T06:00:00Z",
                  "room": {
                    "id": "%s",
                    "buildingId": "%s",
                    "name": "A-101",
                    "capacity": 30,
                    "type": "LECTURE",
                    "equipment": ["projector"]
                  }
                }
                """.formatted(UUID.randomUUID(), roomId, buildingId);
    }

    private static String bookingCreatedJson(UUID roomId, String createdAt, String start, String end) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "BOOKING_CREATED",
                  "timestamp": "%s",
                  "booking": {
                    "id": "%s",
                    "roomId": "%s",
                    "organizer": "ada@campus.example",
                    "title": "Catch-up Check",
                    "start": "%s",
                    "end": "%s",
                    "expectedAttendees": 10,
                    "status": "CONFIRMED",
                    "createdAt": "%s"
                  }
                }
                """.formatted(UUID.randomUUID(), createdAt, UUID.randomUUID(), roomId, start, end, createdAt);
    }

    private static String sensorReadingJson(UUID roomId, String timestamp, int peopleCount) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "SENSOR_READING",
                  "timestamp": "%s",
                  "roomId": "%s",
                  "peopleCount": %d
                }
                """.formatted(UUID.randomUUID(), timestamp, roomId, peopleCount);
    }
}

package it.lap.roomflow.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "roomflow.analytics.stream.signal-interval=PT0.25S",
                "roomflow.analytics.stream.heartbeat-interval=PT0.8S",
                "roomflow.kafka.retry-backoff=PT0.05S"
        })
class ChangeSignalStreamTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    private int port;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private KafkaContainer kafkaContainer;

    @BeforeEach
    void cleanDatabase() {
        jdbc.sql("TRUNCATE TABLE room, booking, room_current_occupancy, occupancy_reading, processed_event")
                .update();
    }

    @Test
    void streamsConnectedCommentHeartbeatAndAllThreeChangeSignals() throws Exception {
        try (SseTestClient client = openStream()) {
            assertThat(client.awaitComment("connected", Duration.ofSeconds(5))).isTrue();
            assertThat(client.awaitComment("heartbeat", Duration.ofSeconds(5))).isTrue();

            UUID roomId = UUID.randomUUID();
            UUID bookingId = UUID.randomUUID();
            kafkaTemplate.send("catalog.rooms", roomId.toString(),
                    roomCreatedJson(UUID.randomUUID(), roomId, "Live Stream Room"));
            kafkaTemplate.send("bookings.events", roomId.toString(),
                    bookingCreatedJson(UUID.randomUUID(), bookingId, roomId));
            kafkaTemplate.send("sensors.occupancy", roomId.toString(),
                    sensorReadingJson(UUID.randomUUID(), roomId, 12));
            kafkaTemplate.flush();

            List<SseFrame> received = new ArrayList<>();
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                client.drainFrames(received);
                assertThat(received)
                        .extracting(SseFrame::event)
                        .contains("rooms-changed", "bookings-changed", "occupancy-changed");
            });

            for (SseFrame frame : received) {
                assertThat(frame.id()).isNull();
                JsonNode payload = JSON.readTree(frame.data());
                assertThat(payload.hasNonNull("at")).isTrue();
                assertThat(Instant.parse(payload.get("at").asString())).isNotNull();
            }
        }
    }

    @Test
    void coalescesBurstOfSameKindIntoFewerSignals() throws Exception {
        try (SseTestClient client = openStream()) {
            assertThat(client.awaitComment("connected", Duration.ofSeconds(5))).isTrue();

            UUID roomId = UUID.randomUUID();
            List<UUID> eventIds = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                UUID eventId = UUID.randomUUID();
                eventIds.add(eventId);
                kafkaTemplate.send("sensors.occupancy", roomId.toString(),
                        sensorReadingJson(eventId, roomId, 10 + i));
            }
            kafkaTemplate.flush();

            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                Integer processedCount = jdbc.sql("SELECT COUNT(*) FROM occupancy_reading WHERE room_id = :roomId")
                        .param("roomId", roomId)
                        .query(Integer.class)
                        .single();
                assertThat(processedCount).isEqualTo(eventIds.size());
            });

            List<SseFrame> frames = new ArrayList<>();
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                client.drainFrames(frames);
                assertThat(frames).extracting(SseFrame::event).contains("occupancy-changed");
            });

            // Quiet window of several signal intervals: a broken coalescing would deliver its remaining signals here.
            await().during(Duration.ofMillis(1000)).atMost(Duration.ofSeconds(3)).untilAsserted(() -> {
                client.drainFrames(frames);
                assertThat(frames)
                        .filteredOn(frame -> "occupancy-changed".equals(frame.event()))
                        .hasSizeLessThan(eventIds.size());
            });
        }
    }

    @Test
    void duplicateContractEventSendsNoSignal() throws Exception {
        String contractBookingJson = EventContractTests.readContract("booking-created.json");
        UUID contractBookingId = UUID.fromString("7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d");
        UUID contractRoomId = UUID.fromString("00000000-0000-4000-a000-000000000101");

        try (SseTestClient client = openStream();
             AdminClient admin = AdminClient.create(Map.of(
                     AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers()))) {
            assertThat(client.awaitComment("connected", Duration.ofSeconds(5))).isTrue();

            RecordMetadata firstMeta = kafkaTemplate
                    .send("bookings.events", contractRoomId.toString(), contractBookingJson)
                    .get(10, TimeUnit.SECONDS)
                    .getRecordMetadata();

            List<SseFrame> initialFrames = new ArrayList<>();
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                client.drainFrames(initialFrames);
                assertThat(initialFrames).extracting(SseFrame::event).contains("bookings-changed");
                Integer count = jdbc.sql("SELECT COUNT(*) FROM booking WHERE id = :id")
                        .param("id", contractBookingId)
                        .query(Integer.class)
                        .single();
                assertThat(count).isEqualTo(1);
            });
            awaitCommittedOffset(admin, firstMeta);

            // Drain any trailing frame from the first event and confirm the stream is quiet before re-delivering.
            client.drainFrames(new ArrayList<>());
            List<SseFrame> quietFrames = new ArrayList<>();
            await().during(Duration.ofMillis(350)).atMost(Duration.ofSeconds(2)).untilAsserted(() -> {
                client.drainFrames(quietFrames);
                assertThat(quietFrames).extracting(SseFrame::event).doesNotContain("bookings-changed");
            });

            RecordMetadata duplicateMeta = kafkaTemplate
                    .send("bookings.events", contractRoomId.toString(), contractBookingJson)
                    .get(10, TimeUnit.SECONDS)
                    .getRecordMetadata();
            awaitCommittedOffset(admin, duplicateMeta);

            List<SseFrame> postDuplicateFrames = new ArrayList<>();
            await().during(Duration.ofMillis(500)).atMost(Duration.ofSeconds(2)).untilAsserted(() -> {
                client.drainFrames(postDuplicateFrames);
                assertThat(postDuplicateFrames)
                        .extracting(SseFrame::event)
                        .doesNotContain("bookings-changed");
            });
        }
    }

    @Test
    void disconnectedClientDoesNotBreakOtherClientsOrEventProcessing() throws Exception {
        try (SseTestClient clientA = openStream();
             SseTestClient clientB = openStream()) {
            assertThat(clientA.awaitComment("connected", Duration.ofSeconds(5))).isTrue();
            assertThat(clientB.awaitComment("connected", Duration.ofSeconds(5))).isTrue();

            clientA.close();

            UUID roomId = UUID.randomUUID();
            UUID bookingId = UUID.randomUUID();
            kafkaTemplate.send("bookings.events", roomId.toString(),
                    bookingCreatedJson(UUID.randomUUID(), bookingId, roomId));
            kafkaTemplate.flush();

            List<SseFrame> frames = new ArrayList<>();
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                clientB.drainFrames(frames);
                assertThat(frames).extracting(SseFrame::event).contains("bookings-changed");
                Integer count = jdbc.sql("SELECT COUNT(*) FROM booking WHERE id = :id")
                        .param("id", bookingId)
                        .query(Integer.class)
                        .single();
                assertThat(count).isEqualTo(1);
            });
        }
    }

    @Test
    void openApiDocumentsStreamEndpoint() throws Exception {
        try (HttpClient httpClient = HttpClient.newHttpClient()) {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v3/api-docs"))
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);

            JsonNode doc = JSON.readTree(response.body());
            JsonNode streamOp = doc.path("paths").path("/analytics/stream").path("get");
            assertThat(streamOp.isMissingNode()).isFalse();
            assertThat(streamOp.path("description").asString())
                    .contains("rooms-changed")
                    .contains("bookings-changed")
                    .contains("occupancy-changed");
            assertThat(streamOp.path("responses").path("200").path("content").has("text/event-stream")).isTrue();
        }
    }

    private static void awaitCommittedOffset(AdminClient admin, RecordMetadata metadata) {
        TopicPartition partition = new TopicPartition(metadata.topic(), metadata.partition());
        long targetOffset = metadata.offset() + 1;
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            Map<TopicPartition, OffsetAndMetadata> offsets = admin
                    .listConsumerGroupOffsets("analytics-service")
                    .partitionsToOffsetAndMetadata()
                    .get(10, TimeUnit.SECONDS);
            OffsetAndMetadata committed = offsets.get(partition);
            assertThat(committed).isNotNull();
            assertThat(committed.offset()).isGreaterThanOrEqualTo(targetOffset);
        });
    }

    private SseTestClient openStream() throws Exception {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/analytics/stream"))
                .header("Accept", "text/event-stream")
                .GET()
                .build();
        HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElse(""))
                .contains("text/event-stream");
        return new SseTestClient(httpClient, response.body());
    }

    private static String roomCreatedJson(UUID eventId, UUID roomId, String name) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "ROOM_CREATED",
                  "timestamp": "2026-12-09T08:00:00Z",
                  "room": {
                    "id": "%s",
                    "buildingId": "00000000-0000-4000-a000-0000000000b1",
                    "name": "%s",
                    "capacity": 20,
                    "type": "MEETING",
                    "equipment": []
                  }
                }
                """.formatted(eventId, roomId, name);
    }

    private static String bookingCreatedJson(UUID eventId, UUID bookingId, UUID roomId) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "BOOKING_CREATED",
                  "timestamp": "2026-12-09T08:15:00Z",
                  "booking": {
                    "id": "%s",
                    "roomId": "%s",
                    "organizer": "ada.lovelace@campus.example",
                    "title": "SSE Stream Check",
                    "start": "2026-12-09T10:00:00Z",
                    "end": "2026-12-09T11:30:00Z",
                    "expectedAttendees": 10,
                    "status": "CONFIRMED",
                    "createdAt": "2026-12-09T08:15:00Z"
                  }
                }
                """.formatted(eventId, bookingId, roomId);
    }

    private static String sensorReadingJson(UUID eventId, UUID roomId, int peopleCount) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "SENSOR_READING",
                  "timestamp": "2026-12-09T10:02:30Z",
                  "roomId": "%s",
                  "peopleCount": %d
                }
                """.formatted(eventId, roomId, peopleCount);
    }

    private record SseFrame(String event, String data, String id) {
    }

    private static final class SseTestClient implements AutoCloseable {

        private final HttpClient httpClient;
        private final InputStream body;
        private final ExecutorService executor = Executors.newSingleThreadExecutor();
        private final BlockingQueue<String> comments = new LinkedBlockingQueue<>();
        private final BlockingQueue<SseFrame> frames = new LinkedBlockingQueue<>();
        private volatile boolean closed;

        private SseTestClient(HttpClient httpClient, InputStream body) {
            this.httpClient = httpClient;
            this.body = body;
            this.executor.submit(this::readLoop);
        }

        private void readLoop() {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                String event = null;
                StringBuilder data = new StringBuilder();
                String id = null;
                String line;
                while (!closed && (line = reader.readLine()) != null) {
                    if (line.isEmpty()) {
                        if (event != null || !data.isEmpty()) {
                            frames.add(new SseFrame(event, data.toString(), id));
                            event = null;
                            data.setLength(0);
                            id = null;
                        }
                    } else if (line.startsWith(":")) {
                        comments.add(line.substring(1).trim());
                    } else if (line.startsWith("event:")) {
                        event = line.substring("event:".length()).trim();
                    } else if (line.startsWith("data:")) {
                        if (!data.isEmpty()) {
                            data.append('\n');
                        }
                        data.append(line.substring("data:".length()).trim());
                    } else if (line.startsWith("id:")) {
                        id = line.substring("id:".length()).trim();
                    }
                }
            } catch (IOException ignored) {
                // Expected when the test closes the SSE stream.
            }
        }

        boolean awaitComment(String expected, Duration timeout) throws InterruptedException {
            long deadline = System.nanoTime() + timeout.toNanos();
            while (System.nanoTime() < deadline) {
                long remainingMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
                String comment = comments.poll(remainingMs, TimeUnit.MILLISECONDS);
                if (expected.equals(comment)) {
                    return true;
                }
            }
            return false;
        }

        void drainFrames(List<SseFrame> target) {
            frames.drainTo(target);
        }

        @Override
        public void close() {
            closed = true;
            try {
                body.close();
            } catch (IOException ignored) {
                // Already closed.
            }
            executor.shutdownNow();
            httpClient.close();
        }
    }
}

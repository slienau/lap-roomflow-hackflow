package it.lap.roomflow.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import it.lap.roomflow.notification.booking.BookingEvent;
import it.lap.roomflow.notification.booking.BookingNotificationService;
import it.lap.roomflow.notification.booking.NotificationMailSender;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "roomflow.kafka.retry-backoff=PT0.05S")
class BookingNotificationTests {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final String CONSUMER_GROUP_ID = "notification-service";

    @SuppressWarnings("resource")
    private static final GenericContainer<?> MAILHOG = new GenericContainer<>("mailhog/mailhog:v1.0.1")
            .withExposedPorts(1025, 8025)
            .waitingFor(Wait.forHttp("/api/v2/messages").forPort(8025));

    @DynamicPropertySource
    static void mailProperties(DynamicPropertyRegistry registry) {
        if (!MAILHOG.isRunning()) {
            MAILHOG.start();
        }
        registry.add("spring.mail.host", MAILHOG::getHost);
        registry.add("spring.mail.port", () -> MAILHOG.getMappedPort(1025));
    }

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private KafkaContainer kafkaContainer;

    @Autowired
    private KafkaListenerEndpointRegistry registry;

    @MockitoSpyBean
    private NotificationMailSender mailSender;

    @MockitoSpyBean
    private BookingNotificationService bookingNotificationService;

    @MockitoSpyBean
    private JsonMapper jsonMapper;

    private final HttpClient httpClient = HttpClient.newHttpClient();
    private final JsonMapper mailhogJsonMapper = JsonMapper.builder().build();

    @BeforeEach
    void clearMailhogAndDatabase() throws Exception {
        HttpRequest deleteRequest = HttpRequest.newBuilder(mailhogUri("/api/v1/messages"))
                .DELETE()
                .build();
        HttpResponse<Void> response = httpClient.send(deleteRequest, HttpResponse.BodyHandlers.discarding());
        assertThat(response.statusCode()).isEqualTo(200);
        jdbc.sql("TRUNCATE TABLE room, processed_event").update();
    }

    @Test
    void sendsConfirmationEmailWithRoomNameAndCampusTimezone() throws Exception {
        UUID roomId = UUID.randomUUID();
        UUID roomEventId = UUID.randomUUID();
        UUID bookingEventId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        kafkaTemplate.send("catalog.rooms", roomId.toString(),
                roomCreatedJson(roomEventId, roomId, "A-101 Lecture Hall")).get();
        await().atMost(TIMEOUT)
                .untilAsserted(() -> assertThat(countById("room", "id", roomId)).isEqualTo(1));

        kafkaTemplate.send("bookings.events", roomId.toString(),
                bookingEventJson(bookingEventId, "BOOKING_CREATED", bookingId, roomId,
                        "ada.lovelace@campus.example", "Distributed Systems Lecture", "CONFIRMED", null)).get();

        await().atMost(TIMEOUT)
                .untilAsserted(() -> assertThat(fetchMessages()).hasSize(1));

        MailhogMessage mail = fetchMessages().getFirst();
        assertThat(mail.recipients()).containsExactly("ada.lovelace@campus.example");
        assertThat(mail.subject()).isEqualTo("Booking confirmed: Distributed Systems Lecture");
        assertThat(mail.body())
                .contains("A-101 Lecture Hall")
                .contains("Distributed Systems Lecture")
                .contains("2026-12-09 11:00 CET")
                .contains("2026-12-09 12:30 CET");
    }

    @Test
    void sendsNoShowWarningEmail() throws Exception {
        UUID roomId = UUID.randomUUID();
        UUID roomEventId = UUID.randomUUID();
        UUID bookingEventId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        kafkaTemplate.send("catalog.rooms", roomId.toString(),
                roomCreatedJson(roomEventId, roomId, "B-202 Seminar Room")).get();
        await().atMost(TIMEOUT)
                .untilAsserted(() -> assertThat(countById("room", "id", roomId)).isEqualTo(1));

        kafkaTemplate.send("bookings.events", roomId.toString(),
                bookingEventJson(bookingEventId, "BOOKING_NO_SHOW", bookingId, roomId,
                        "grace.hopper@campus.example", "Compiler Design Lab", "NO_SHOW", null)).get();

        await().atMost(TIMEOUT)
                .untilAsserted(() -> assertThat(fetchMessages()).hasSize(1));

        MailhogMessage mail = fetchMessages().getFirst();
        assertThat(mail.recipients()).containsExactly("grace.hopper@campus.example");
        assertThat(mail.subject()).isEqualTo("No-show warning: Compiler Design Lab");
        assertThat(mail.body())
                .contains("released because nobody showed up")
                .contains("B-202 Seminar Room")
                .contains("Compiler Design Lab")
                .contains("2026-12-09 11:00 CET")
                .contains("2026-12-09 12:30 CET");
    }

    @Test
    void sendsCancellationEmailOnlyForRoomDeletedReason() throws Exception {
        UUID roomId = UUID.randomUUID();
        UUID roomEventId = UUID.randomUUID();
        UUID userCancelEventId = UUID.randomUUID();
        UUID roomDeletedEventId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        kafkaTemplate.send("catalog.rooms", roomId.toString(),
                roomCreatedJson(roomEventId, roomId, "C-303 Lab")).get();
        await().atMost(TIMEOUT)
                .untilAsserted(() -> assertThat(countById("room", "id", roomId)).isEqualTo(1));

        kafkaTemplate.send("bookings.events", roomId.toString(),
                bookingEventJson(userCancelEventId, "BOOKING_CANCELLED", bookingId, roomId,
                        "alan.turing@campus.example", "Cryptography Seminar", "CANCELLED", "USER")).get();

        await().atMost(TIMEOUT)
                .untilAsserted(() -> assertThat(countById("processed_event", "event_id", userCancelEventId))
                        .isEqualTo(1));
        assertThat(fetchMessages()).isEmpty();

        kafkaTemplate.send("bookings.events", roomId.toString(),
                bookingEventJson(roomDeletedEventId, "BOOKING_CANCELLED", bookingId, roomId,
                        "alan.turing@campus.example", "Cryptography Seminar", "CANCELLED", "ROOM_DELETED")).get();

        await().atMost(TIMEOUT)
                .untilAsserted(() -> assertThat(fetchMessages()).hasSize(1));

        MailhogMessage mail = fetchMessages().getFirst();
        assertThat(mail.recipients()).containsExactly("alan.turing@campus.example");
        assertThat(mail.subject()).isEqualTo("Booking cancelled: Cryptography Seminar");
        assertThat(mail.body())
                .contains("room was removed")
                .contains("C-303 Lab")
                .contains("Cryptography Seminar")
                .contains("2026-12-09 11:00 CET")
                .contains("2026-12-09 12:30 CET");
    }

    @Test
    void sendsNoMailForDemoHistoryBookingsButStillRecordsTheirEvents() throws Exception {
        UUID roomId = UUID.randomUUID();
        UUID historyBookingId = UUID.randomUUID();
        UUID createdEventId = UUID.randomUUID();
        UUID noShowEventId = UUID.randomUUID();
        UUID liveEventId = UUID.randomUUID();

        kafkaTemplate.send("bookings.events", roomId.toString(),
                bookingEventJson(createdEventId, "BOOKING_CREATED", historyBookingId, roomId,
                        "ada.lovelace@campus.example", "Study Group [history]", "CONFIRMED", null)).get();
        kafkaTemplate.send("bookings.events", roomId.toString(),
                bookingEventJson(noShowEventId, "BOOKING_NO_SHOW", historyBookingId, roomId,
                        "ada.lovelace@campus.example", "Study Group [history]", "NO_SHOW", null)).get();
        // A live booking after them in the same partition: once its mail is there, the two before were handled.
        kafkaTemplate.send("bookings.events", roomId.toString(),
                bookingEventJson(liveEventId, "BOOKING_CREATED", UUID.randomUUID(), roomId,
                        "ada.lovelace@campus.example", "Study Group", "CONFIRMED", null)).get();

        await().atMost(TIMEOUT)
                .untilAsserted(() -> assertThat(fetchMessages()).hasSize(1));
        assertThat(fetchMessages().getFirst().subject()).isEqualTo("Booking confirmed: Study Group");
        assertThat(countById("processed_event", "event_id", createdEventId)).isEqualTo(1);
        assertThat(countById("processed_event", "event_id", noShowEventId)).isEqualTo(1);
    }

    @Test
    void stillMailsALiveBookingWhoseTitleEndsWithTheHistoryMark() throws Exception {
        UUID roomId = UUID.randomUUID();
        // Events that happen now: a booking a user made today, and the no-show of a short one decided right at its
        // end, so the booking has already ended when the event arrives. Neither is part of the seeded history.
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        String created = bookingEventJson(UUID.randomUUID(), "BOOKING_CREATED", UUID.randomUUID(), roomId,
                "ada.lovelace@campus.example", "Retro [history]", "CONFIRMED", null)
                .replace("2026-12-09T08:15:00Z", now.toString());
        String noShow = bookingEventJson(UUID.randomUUID(), "BOOKING_NO_SHOW", UUID.randomUUID(), roomId,
                "ada.lovelace@campus.example", "Quick sync [history]", "NO_SHOW", null)
                .replace("2026-12-09T08:15:00Z", now.minus(Duration.ofMinutes(40)).toString())
                .replace("2026-12-09T10:00:00Z", now.minus(Duration.ofMinutes(10)).toString())
                .replace("2026-12-09T11:30:00Z", now.minus(Duration.ofMinutes(1)).toString())
                .replaceFirst(now.minus(Duration.ofMinutes(40)).toString(), now.toString());

        kafkaTemplate.send("bookings.events", roomId.toString(), created).get();
        kafkaTemplate.send("bookings.events", roomId.toString(), noShow).get();

        await().atMost(TIMEOUT)
                .untilAsserted(() -> assertThat(fetchMessages()).hasSize(2));
        assertThat(fetchMessages()).extracting(MailhogMessage::subject).containsExactlyInAnyOrder(
                "Booking confirmed: Retro [history]", "No-show warning: Quick sync [history]");
    }

    @Test
    void fallsBackToRoomIdWhenRoomIsMissing() throws Exception {
        UUID unknownRoomId = UUID.randomUUID();
        UUID bookingEventId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        kafkaTemplate.send("bookings.events", unknownRoomId.toString(),
                bookingEventJson(bookingEventId, "BOOKING_CREATED", bookingId, unknownRoomId,
                        "katherine.johnson@campus.example", "Orbital Mechanics", "CONFIRMED", null)).get();

        await().atMost(TIMEOUT)
                .untilAsserted(() -> assertThat(fetchMessages()).hasSize(1));

        MailhogMessage mail = fetchMessages().getFirst();
        assertThat(mail.recipients()).containsExactly("katherine.johnson@campus.example");
        assertThat(mail.subject()).isEqualTo("Booking confirmed: Orbital Mechanics");
        assertThat(mail.body()).contains(unknownRoomId.toString());
    }

    @Test
    void skipsDuplicateEventIdWithoutSendingDuplicateEmail() throws Exception {
        UUID roomId = UUID.randomUUID();
        UUID duplicateEventId = UUID.randomUUID();
        UUID duplicateBookingId = UUID.randomUUID();
        UUID sentinelEventId = UUID.randomUUID();
        UUID sentinelBookingId = UUID.randomUUID();

        String duplicatePayload = bookingEventJson(duplicateEventId, "BOOKING_CREATED", duplicateBookingId, roomId,
                "margaret.hamilton@campus.example", "Flight Software Review", "CONFIRMED", null);
        String sentinelPayload = bookingEventJson(sentinelEventId, "BOOKING_CREATED", sentinelBookingId, roomId,
                "margaret.hamilton@campus.example", "Sentinel Follow-Up", "CONFIRMED", null);

        kafkaTemplate.send("bookings.events", roomId.toString(), duplicatePayload).get();
        kafkaTemplate.send("bookings.events", roomId.toString(), duplicatePayload).get();
        kafkaTemplate.send("bookings.events", roomId.toString(), sentinelPayload).get();

        await().atMost(TIMEOUT)
                .untilAsserted(() -> assertThat(countById("processed_event", "event_id", sentinelEventId))
                        .isEqualTo(1));

        List<MailhogMessage> messages = fetchMessages();
        assertThat(messages).hasSize(2);
        assertThat(messages)
                .extracting(MailhogMessage::subject)
                .containsExactlyInAnyOrder(
                        "Booking confirmed: Flight Software Review",
                        "Booking confirmed: Sentinel Follow-Up");
    }

    @Test
    void catchesUpAfterDowntimeWithoutSendingDuplicates() throws Exception {
        UUID roomId = UUID.randomUUID();
        UUID roomEventId = UUID.randomUUID();
        UUID preBookingEventId = UUID.randomUUID();
        UUID preBookingId = UUID.randomUUID();
        UUID missedCreatedEventId = UUID.randomUUID();
        UUID missedCreatedBookingId = UUID.randomUUID();
        UUID missedNoShowEventId = UUID.randomUUID();
        UUID missedNoShowBookingId = UUID.randomUUID();

        RecordMetadata roomMeta = kafkaTemplate.send("catalog.rooms", roomId.toString(),
                        roomCreatedJson(roomEventId, roomId, "D-404 Auditorium"))
                .get()
                .getRecordMetadata();
        await().atMost(TIMEOUT)
                .untilAsserted(() -> assertThat(countById("room", "id", roomId)).isEqualTo(1));

        RecordMetadata bookingMeta = kafkaTemplate.send("bookings.events", roomId.toString(),
                        bookingEventJson(preBookingEventId, "BOOKING_CREATED", preBookingId, roomId,
                                "ada.lovelace@campus.example", "Pre-Downtime Lecture", "CONFIRMED", null))
                .get()
                .getRecordMetadata();
        await().atMost(TIMEOUT).untilAsserted(() -> {
            assertThat(countById("processed_event", "event_id", roomEventId)).isEqualTo(1);
            assertThat(countById("processed_event", "event_id", preBookingEventId)).isEqualTo(1);
            assertThat(fetchMessages()).hasSize(1);
        });

        registry.stop();
        assertThat(registry.isRunning()).isFalse();

        try {
            kafkaTemplate.send("bookings.events", roomId.toString(),
                    bookingEventJson(missedCreatedEventId, "BOOKING_CREATED", missedCreatedBookingId, roomId,
                            "ada.lovelace@campus.example", "Missed Booking Created", "CONFIRMED", null)).get();
            kafkaTemplate.send("bookings.events", roomId.toString(),
                    bookingEventJson(missedNoShowEventId, "BOOKING_NO_SHOW", missedNoShowBookingId, roomId,
                            "ada.lovelace@campus.example", "Missed Booking No-Show", "NO_SHOW", null)).get();

            await().during(Duration.ofSeconds(2))
                    .atMost(Duration.ofSeconds(3))
                    .untilAsserted(() -> assertThat(fetchMessages()).hasSize(1));

            try (AdminClient admin = AdminClient.create(Map.of(
                    AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers()))) {
                Map<TopicPartition, OffsetAndMetadata> offsets = admin
                        .listConsumerGroupOffsets(CONSUMER_GROUP_ID)
                        .partitionsToOffsetAndMetadata()
                        .get(10, TimeUnit.SECONDS);
                TopicPartition roomsPartition = new TopicPartition("catalog.rooms", roomMeta.partition());
                TopicPartition bookingsPartition = new TopicPartition("bookings.events", bookingMeta.partition());
                assertThat(offsets.get(roomsPartition)).isNotNull();
                assertThat(offsets.get(roomsPartition).offset()).isEqualTo(roomMeta.offset() + 1);
                assertThat(offsets.get(bookingsPartition)).isNotNull();
                assertThat(offsets.get(bookingsPartition).offset()).isEqualTo(bookingMeta.offset() + 1);
            }
        } finally {
            registry.start();
        }

        await().atMost(TIMEOUT).untilAsserted(() -> {
            assertThat(countById("processed_event", "event_id", missedCreatedEventId)).isEqualTo(1);
            assertThat(countById("processed_event", "event_id", missedNoShowEventId)).isEqualTo(1);
            assertThat(fetchMessages()).hasSize(3);
        });

        List<MailhogMessage> messages = fetchMessages();
        assertThat(messages)
                .extracting(MailhogMessage::subject)
                .containsExactlyInAnyOrder(
                        "Booking confirmed: Pre-Downtime Lecture",
                        "Booking confirmed: Missed Booking Created",
                        "No-show warning: Missed Booking No-Show");
        assertThat(messages)
                .filteredOn(m -> m.body().contains("D-404 Auditorium"))
                .hasSize(3);
    }

    @Test
    void retriesMailFailureThreeTimesThenDeadLettersAndContinues() throws Exception {
        UUID roomId = UUID.randomUUID();
        UUID failingEventId = UUID.randomUUID();
        UUID failingBookingId = UUID.randomUUID();
        UUID nextEventId = UUID.randomUUID();
        UUID nextBookingId = UUID.randomUUID();

        doThrow(new MailSendException("Simulated SMTP outage"))
                .when(mailSender)
                .sendBookingConfirmed(argThat(booking -> failingBookingId.equals(booking.id())), any());

        String failingPayload = bookingEventJson(failingEventId, "BOOKING_CREATED", failingBookingId, roomId,
                "ada.lovelace@campus.example", "Failing Notification", "CONFIRMED", null);
        String nextPayload = bookingEventJson(nextEventId, "BOOKING_CREATED", nextBookingId, roomId,
                "ada.lovelace@campus.example", "Subsequent Notification", "CONFIRMED", null);

        kafkaTemplate.send("bookings.events", roomId.toString(), failingPayload).get();
        kafkaTemplate.send("bookings.events", roomId.toString(), nextPayload).get();

        List<ConsumerRecord<String, String>> dltRecords = pollDlt("bookings.events.DLT", failingPayload);
        assertThat(dltRecords).anySatisfy(record -> {
            assertThat(record.key()).isEqualTo(roomId.toString());
            assertThat(record.value()).isEqualTo(failingPayload);
        });

        verify(mailSender, times(3))
                .sendBookingConfirmed(argThat(booking -> failingBookingId.equals(booking.id())), any());
        assertThat(countById("processed_event", "event_id", failingEventId)).isZero();

        await().atMost(TIMEOUT).untilAsserted(() -> {
            assertThat(countById("processed_event", "event_id", nextEventId)).isEqualTo(1);
            assertThat(fetchMessages()).hasSize(1);
        });

        MailhogMessage delivered = fetchMessages().getFirst();
        assertThat(delivered.subject()).isEqualTo("Booking confirmed: Subsequent Notification");
    }

    @Test
    void deadLettersInvalidJsonAndUnknownEventTypeWithoutRetries() throws Exception {
        UUID roomId = UUID.randomUUID();
        String malformedPayload = "{not-valid-json-" + UUID.randomUUID();
        UUID unknownEventId = UUID.randomUUID();
        UUID unknownBookingId = UUID.randomUUID();
        String unknownTypePayload = bookingEventJson(unknownEventId, "BOOKING_UNKNOWN", unknownBookingId, roomId,
                "ada.lovelace@campus.example", "Unknown Type", "CONFIRMED", null);

        kafkaTemplate.send("bookings.events", roomId.toString(), malformedPayload).get();
        kafkaTemplate.send("bookings.events", roomId.toString(), unknownTypePayload).get();

        List<ConsumerRecord<String, String>> malformedDlt = pollDlt("bookings.events.DLT", malformedPayload);
        assertThat(malformedDlt).anySatisfy(record -> {
            assertThat(record.key()).isEqualTo(roomId.toString());
            assertThat(record.value()).isEqualTo(malformedPayload);
        });
        verify(jsonMapper, times(1)).readValue(malformedPayload, BookingEvent.class);

        List<ConsumerRecord<String, String>> unknownTypeDlt = pollDlt("bookings.events.DLT", unknownTypePayload);
        assertThat(unknownTypeDlt).anySatisfy(record -> {
            assertThat(record.key()).isEqualTo(roomId.toString());
            assertThat(record.value()).isEqualTo(unknownTypePayload);
        });
        verify(jsonMapper, times(1)).readValue(unknownTypePayload, BookingEvent.class);
        assertThat(countById("processed_event", "event_id", unknownEventId)).isZero();
        assertThat(fetchMessages()).isEmpty();
    }

    @Test
    void retriesContractViolationThreeTimesThenDeadLettersWithoutSendingMail() throws Exception {
        UUID roomId = UUID.randomUUID();
        UUID invalidEventId = UUID.randomUUID();
        UUID invalidBookingId = UUID.randomUUID();
        String blankTitlePayload = bookingEventJson(invalidEventId, "BOOKING_CREATED", invalidBookingId, roomId,
                "ada.lovelace@campus.example", "   ", "CONFIRMED", null);

        kafkaTemplate.send("bookings.events", roomId.toString(), blankTitlePayload).get();

        List<ConsumerRecord<String, String>> dltRecords = pollDlt("bookings.events.DLT", blankTitlePayload);
        assertThat(dltRecords).anySatisfy(record -> {
            assertThat(record.key()).isEqualTo(roomId.toString());
            assertThat(record.value()).isEqualTo(blankTitlePayload);
        });

        verify(bookingNotificationService, times(3))
                .handle(argThat(event -> invalidEventId.equals(event.eventId())));
        assertThat(countById("processed_event", "event_id", invalidEventId)).isZero();
        assertThat(fetchMessages()).isEmpty();
    }

    private int countById(String table, String column, UUID id) {
        return jdbc.sql("SELECT COUNT(*) FROM " + table + " WHERE " + column + " = :id")
                .param("id", id)
                .query(Integer.class)
                .single();
    }

    private URI mailhogUri(String path) {
        return URI.create("http://" + MAILHOG.getHost() + ":" + MAILHOG.getMappedPort(8025) + path);
    }

    private List<MailhogMessage> fetchMessages() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(mailhogUri("/api/v2/messages"))
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode root = mailhogJsonMapper.readTree(response.body());
        List<MailhogMessage> messages = new ArrayList<>();
        for (JsonNode item : root.path("items")) {
            List<String> recipients = new ArrayList<>();
            for (JsonNode to : item.path("Raw").path("To")) {
                recipients.add(to.asString(""));
            }
            JsonNode subjectNode = item.path("Content").path("Headers").path("Subject");
            String subject = subjectNode.isArray() && !subjectNode.isEmpty()
                    ? subjectNode.get(0).asString("")
                    : "";
            String body = item.path("Content").path("Body").asString("");
            messages.add(new MailhogMessage(recipients, subject, body));
        }
        return messages;
    }

    private List<ConsumerRecord<String, String>> pollDlt(String dltTopic, String expectedValue) {
        Map<String, Object> props = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "dlt-verifier-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.METADATA_MAX_AGE_CONFIG, 500,
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<ConsumerRecord<String, String>> collected = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(dltTopic));
            await().atMost(TIMEOUT).untilAsserted(() -> {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(200));
                records.forEach(collected::add);
                assertThat(collected).anyMatch(r -> expectedValue.equals(r.value()));
            });
        }
        return collected;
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
                    "capacity": 120,
                    "type": "LECTURE",
                    "equipment": ["projector"]
                  }
                }
                """.formatted(eventId, roomId, name);
    }

    private static String bookingEventJson(
            UUID eventId,
            String eventType,
            UUID bookingId,
            UUID roomId,
            String organizer,
            String title,
            String status,
            String reason) {
        String reasonField = reason == null ? "" : ",\n  \"reason\": \"%s\"".formatted(reason);
        return """
                {
                  "eventId": "%s",
                  "eventType": "%s",
                  "timestamp": "2026-12-09T08:15:00Z",
                  "booking": {
                    "id": "%s",
                    "roomId": "%s",
                    "organizer": "%s",
                    "title": "%s",
                    "start": "2026-12-09T10:00:00Z",
                    "end": "2026-12-09T11:30:00Z",
                    "expectedAttendees": 80,
                    "status": "%s",
                    "createdAt": "2026-12-09T08:15:00Z"
                  }%s
                }
                """.formatted(eventId, eventType, bookingId, roomId, organizer, title, status, reasonField);
    }

    private record MailhogMessage(List<String> recipients, String subject, String body) {
    }
}

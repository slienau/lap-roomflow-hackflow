package it.lap.roomflow.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import it.lap.roomflow.notification.booking.BookingEvent;
import it.lap.roomflow.notification.booking.BookingEventType;
import it.lap.roomflow.notification.booking.CancellationReason;
import it.lap.roomflow.notification.kafka.InvalidEventException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

class BookingEventContractTests {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    void deserializesAllBookingContractExamples() throws IOException {
        BookingEvent created = jsonMapper.readValue(readContract("booking-created.json"), BookingEvent.class);
        created.validate();
        assertThat(created.eventId()).isEqualTo(UUID.fromString("5d1e8f20-6a4b-4c7d-9e2f-1a3b5c7d9e01"));
        assertThat(created.eventType()).isEqualTo(BookingEventType.BOOKING_CREATED);
        assertThat(created.timestamp()).isEqualTo(Instant.parse("2026-12-09T08:15:00Z"));
        assertThat(created.reason()).isNull();
        assertThat(created.booking().id()).isEqualTo(UUID.fromString("7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d"));
        assertThat(created.booking().roomId()).isEqualTo(UUID.fromString("00000000-0000-4000-a000-000000000101"));
        assertThat(created.booking().organizer()).isEqualTo("ada.lovelace@campus.example");
        assertThat(created.booking().title()).isEqualTo("Distributed Systems Lecture");
        assertThat(created.booking().start()).isEqualTo(Instant.parse("2026-12-09T10:00:00Z"));
        assertThat(created.booking().end()).isEqualTo(Instant.parse("2026-12-09T11:30:00Z"));
        assertThat(created.booking().expectedAttendees()).isEqualTo(80);
        assertThat(created.booking().status()).isEqualTo("CONFIRMED");
        assertThat(created.booking().createdAt()).isEqualTo(Instant.parse("2026-12-09T08:15:00Z"));

        BookingEvent updated = jsonMapper.readValue(readContract("booking-updated.json"), BookingEvent.class);
        updated.validate();
        assertThat(updated.eventId()).isEqualTo(UUID.fromString("5d1e8f20-6a4b-4c7d-9e2f-1a3b5c7d9e02"));
        assertThat(updated.eventType()).isEqualTo(BookingEventType.BOOKING_UPDATED);
        assertThat(updated.booking().expectedAttendees()).isEqualTo(90);
        assertThat(updated.booking().status()).isEqualTo("CONFIRMED");

        BookingEvent cancelled = jsonMapper.readValue(readContract("booking-cancelled.json"), BookingEvent.class);
        cancelled.validate();
        assertThat(cancelled.eventId()).isEqualTo(UUID.fromString("5d1e8f20-6a4b-4c7d-9e2f-1a3b5c7d9e03"));
        assertThat(cancelled.eventType()).isEqualTo(BookingEventType.BOOKING_CANCELLED);
        assertThat(cancelled.booking().status()).isEqualTo("CANCELLED");
        assertThat(cancelled.reason()).isEqualTo(CancellationReason.USER);

        BookingEvent checkedIn = jsonMapper.readValue(readContract("booking-checked-in.json"), BookingEvent.class);
        checkedIn.validate();
        assertThat(checkedIn.eventId()).isEqualTo(UUID.fromString("5d1e8f20-6a4b-4c7d-9e2f-1a3b5c7d9e04"));
        assertThat(checkedIn.eventType()).isEqualTo(BookingEventType.BOOKING_CHECKED_IN);
        assertThat(checkedIn.booking().status()).isEqualTo("CHECKED_IN");

        BookingEvent noShow = jsonMapper.readValue(readContract("booking-no-show.json"), BookingEvent.class);
        noShow.validate();
        assertThat(noShow.eventId()).isEqualTo(UUID.fromString("5d1e8f20-6a4b-4c7d-9e2f-1a3b5c7d9e05"));
        assertThat(noShow.eventType()).isEqualTo(BookingEventType.BOOKING_NO_SHOW);
        assertThat(noShow.booking().status()).isEqualTo("NO_SHOW");
    }

    @Test
    void ignoresUnknownFieldsPerEventContract() {
        String json = """
                {
                  "eventId": "5d1e8f20-6a4b-4c7d-9e2f-1a3b5c7d9e99",
                  "eventType": "BOOKING_CREATED",
                  "timestamp": "2026-12-09T08:15:00Z",
                  "extraEnvelopeField": "ignored",
                  "booking": {
                    "id": "7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d",
                    "roomId": "00000000-0000-4000-a000-000000000101",
                    "organizer": "ada.lovelace@campus.example",
                    "title": "Distributed Systems Lecture",
                    "start": "2026-12-09T10:00:00Z",
                    "end": "2026-12-09T11:30:00Z",
                    "expectedAttendees": 80,
                    "status": "CONFIRMED",
                    "createdAt": "2026-12-09T08:15:00Z",
                    "extraBookingField": 42
                  }
                }
                """;
        BookingEvent event = jsonMapper.readValue(json, BookingEvent.class);
        event.validate();
        assertThat(event.eventId()).isEqualTo(UUID.fromString("5d1e8f20-6a4b-4c7d-9e2f-1a3b5c7d9e99"));
        assertThat(event.booking().title()).isEqualTo("Distributed Systems Lecture");
    }

    @Test
    void rejectsMissingRequiredFieldsOrInvalidWindow() {
        BookingEvent blankTitle = new BookingEvent(
                UUID.randomUUID(),
                BookingEventType.BOOKING_CREATED,
                Instant.parse("2026-12-09T08:15:00Z"),
                new BookingEvent.BookingPayload(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "ada@campus.example",
                        "   ",
                        Instant.parse("2026-12-09T10:00:00Z"),
                        Instant.parse("2026-12-09T11:30:00Z"),
                        10,
                        "CONFIRMED",
                        Instant.parse("2026-12-09T08:15:00Z")),
                null);
        assertThatThrownBy(blankTitle::validate).isInstanceOf(InvalidEventException.class);

        BookingEvent invalidWindow = new BookingEvent(
                UUID.randomUUID(),
                BookingEventType.BOOKING_CREATED,
                Instant.parse("2026-12-09T08:15:00Z"),
                new BookingEvent.BookingPayload(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "ada@campus.example",
                        "Valid Title",
                        Instant.parse("2026-12-09T11:30:00Z"),
                        Instant.parse("2026-12-09T10:00:00Z"),
                        10,
                        "CONFIRMED",
                        Instant.parse("2026-12-09T08:15:00Z")),
                null);
        assertThatThrownBy(invalidWindow::validate).isInstanceOf(InvalidEventException.class);
    }

    @Test
    void rejectsUnknownEventTypeWithJacksonException() {
        String json = """
                {
                  "eventId": "5d1e8f20-6a4b-4c7d-9e2f-1a3b5c7d9e99",
                  "eventType": "BOOKING_UNKNOWN",
                  "timestamp": "2026-12-09T08:15:00Z",
                  "booking": {
                    "id": "7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d",
                    "roomId": "00000000-0000-4000-a000-000000000101",
                    "organizer": "ada@campus.example",
                    "title": "Lecture",
                    "start": "2026-12-09T10:00:00Z",
                    "end": "2026-12-09T11:30:00Z",
                    "expectedAttendees": 10,
                    "status": "CONFIRMED",
                    "createdAt": "2026-12-09T08:15:00Z"
                  }
                }
                """;
        assertThatThrownBy(() -> jsonMapper.readValue(json, BookingEvent.class))
                .isInstanceOf(JacksonException.class);
    }

    static String readContract(String filename) throws IOException {
        Path fromModule = Path.of("../contracts/events", filename);
        Path path = Files.exists(fromModule) ? fromModule : Path.of("contracts/events", filename);
        return Files.readString(path);
    }
}

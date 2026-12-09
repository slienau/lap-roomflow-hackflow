package it.lap.roomflow.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;

import it.lap.roomflow.booking.TestcontainersConfiguration;
import it.lap.roomflow.booking.room.ContractExamples;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every booking event this service publishes serialises, with the application's {@link JsonMapper}, to exactly the
 * shape of its example in contracts/events (ADR 0003). Same context configuration as BookingApplicationTests, so the
 * context is shared.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class BookingEventContractTests {

    private static final UUID BOOKING_ID = UUID.fromString("7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d");
    private static final UUID ROOM_ID = UUID.fromString("00000000-0000-4000-a000-000000000101");

    @Autowired
    private JsonMapper jsonMapper;

    @Test
    void createdEventMatchesContractExample() {
        BookingEvent event = new BookingEvent(UUID.fromString("5d1e8f20-6a4b-4c7d-9e2f-1a3b5c7d9e01"),
                BookingEventType.BOOKING_CREATED, Instant.parse("2026-12-09T08:15:00Z"),
                snapshot(80, BookingStatus.CONFIRMED), null);

        assertMatchesExample(event, "booking-created.json");
    }

    @Test
    void updatedEventMatchesContractExample() {
        BookingEvent event = new BookingEvent(UUID.fromString("5d1e8f20-6a4b-4c7d-9e2f-1a3b5c7d9e02"),
                BookingEventType.BOOKING_UPDATED, Instant.parse("2026-12-09T08:20:00Z"),
                snapshot(90, BookingStatus.CONFIRMED), null);

        assertMatchesExample(event, "booking-updated.json");
    }

    @Test
    void cancelledEventMatchesContractExample() {
        BookingEvent event = new BookingEvent(UUID.fromString("5d1e8f20-6a4b-4c7d-9e2f-1a3b5c7d9e03"),
                BookingEventType.BOOKING_CANCELLED, Instant.parse("2026-12-09T09:00:00Z"),
                snapshot(90, BookingStatus.CANCELLED), CancellationReason.USER);

        assertMatchesExample(event, "booking-cancelled.json");
    }

    @Test
    void checkedInEventMatchesContractExample() {
        BookingEvent event = new BookingEvent(UUID.fromString("5d1e8f20-6a4b-4c7d-9e2f-1a3b5c7d9e04"),
                BookingEventType.BOOKING_CHECKED_IN, Instant.parse("2026-12-09T10:02:30Z"),
                snapshot(90, BookingStatus.CHECKED_IN), null);

        assertMatchesExample(event, "booking-checked-in.json");
    }

    @Test
    void noShowEventMatchesContractExample() {
        BookingEvent event = new BookingEvent(UUID.fromString("5d1e8f20-6a4b-4c7d-9e2f-1a3b5c7d9e05"),
                BookingEventType.BOOKING_NO_SHOW, Instant.parse("2026-12-09T10:15:00Z"),
                snapshot(90, BookingStatus.NO_SHOW), null);

        assertMatchesExample(event, "booking-no-show.json");
    }

    /** The contract has one BOOKING_CANCELLED example, with {@code reason = USER}; the other reason is the only change. */
    @Test
    void cancelledForDeletedRoomEventMatchesContractExample() {
        BookingEvent event = new BookingEvent(UUID.fromString("5d1e8f20-6a4b-4c7d-9e2f-1a3b5c7d9e03"),
                BookingEventType.BOOKING_CANCELLED, Instant.parse("2026-12-09T09:00:00Z"),
                snapshot(90, BookingStatus.CANCELLED), CancellationReason.ROOM_DELETED);

        assertThat(jsonMapper.readTree(jsonMapper.writeValueAsString(event))).isEqualTo(jsonMapper.readTree(
                ContractExamples.read("booking-cancelled.json").replace("\"reason\": \"USER\"",
                        "\"reason\": \"ROOM_DELETED\"")));
    }

    private void assertMatchesExample(BookingEvent event, String example) {
        assertThat(jsonMapper.readTree(jsonMapper.writeValueAsString(event)))
                .isEqualTo(jsonMapper.readTree(ContractExamples.read(example)));
    }

    private static BookingEvent.Snapshot snapshot(int expectedAttendees, BookingStatus status) {
        return new BookingEvent.Snapshot(BOOKING_ID, ROOM_ID, "ada.lovelace@campus.example",
                "Distributed Systems Lecture", Instant.parse("2026-12-09T10:00:00Z"),
                Instant.parse("2026-12-09T11:30:00Z"), expectedAttendees, status,
                Instant.parse("2026-12-09T08:15:00Z"));
    }
}

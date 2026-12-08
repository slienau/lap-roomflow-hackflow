package it.lap.roomflow.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import it.lap.roomflow.analytics.booking.BookingEvent;
import it.lap.roomflow.analytics.booking.BookingEventType;
import it.lap.roomflow.analytics.booking.BookingStatus;
import it.lap.roomflow.analytics.kafka.InvalidEventException;
import it.lap.roomflow.analytics.occupancy.SensorReadingEvent;
import it.lap.roomflow.analytics.room.RoomEvent;
import it.lap.roomflow.analytics.room.RoomEventType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class EventContractTests {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    void deserializesAllRoomContractExamples() throws IOException {
        RoomEvent created = jsonMapper.readValue(readContract("room-created.json"), RoomEvent.class);
        created.validate();
        assertThat(created.eventId()).isEqualTo(UUID.fromString("3f6c1e2a-8b1d-4c39-9a51-0c2f7d1e5a01"));
        assertThat(created.eventType()).isEqualTo(RoomEventType.ROOM_CREATED);
        assertThat(created.room().name()).isEqualTo("A-101 Lecture Hall");
        assertThat(created.room().capacity()).isEqualTo(120);

        RoomEvent updated = jsonMapper.readValue(readContract("room-updated.json"), RoomEvent.class);
        updated.validate();
        assertThat(updated.eventType()).isEqualTo(RoomEventType.ROOM_UPDATED);
        assertThat(updated.room().capacity()).isEqualTo(100);

        RoomEvent deleted = jsonMapper.readValue(readContract("room-deleted.json"), RoomEvent.class);
        deleted.validate();
        assertThat(deleted.eventType()).isEqualTo(RoomEventType.ROOM_DELETED);
    }

    @Test
    void deserializesAllBookingContractExamples() throws IOException {
        BookingEvent created = jsonMapper.readValue(readContract("booking-created.json"), BookingEvent.class);
        created.validate();
        assertThat(created.eventId()).isEqualTo(UUID.fromString("5d1e8f20-6a4b-4c7d-9e2f-1a3b5c7d9e01"));
        assertThat(created.eventType()).isEqualTo(BookingEventType.BOOKING_CREATED);
        assertThat(created.booking().status()).isEqualTo(BookingStatus.CONFIRMED);

        BookingEvent updated = jsonMapper.readValue(readContract("booking-updated.json"), BookingEvent.class);
        updated.validate();
        assertThat(updated.eventType()).isEqualTo(BookingEventType.BOOKING_UPDATED);

        BookingEvent cancelled = jsonMapper.readValue(readContract("booking-cancelled.json"), BookingEvent.class);
        cancelled.validate();
        assertThat(cancelled.eventType()).isEqualTo(BookingEventType.BOOKING_CANCELLED);
        assertThat(cancelled.booking().status()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(cancelled.reason()).isEqualTo("USER");

        BookingEvent checkedIn = jsonMapper.readValue(readContract("booking-checked-in.json"), BookingEvent.class);
        checkedIn.validate();
        assertThat(checkedIn.eventType()).isEqualTo(BookingEventType.BOOKING_CHECKED_IN);
        assertThat(checkedIn.booking().status()).isEqualTo(BookingStatus.CHECKED_IN);

        BookingEvent noShow = jsonMapper.readValue(readContract("booking-no-show.json"), BookingEvent.class);
        noShow.validate();
        assertThat(noShow.eventType()).isEqualTo(BookingEventType.BOOKING_NO_SHOW);
        assertThat(noShow.booking().status()).isEqualTo(BookingStatus.NO_SHOW);
    }

    @Test
    void deserializesSensorReadingContractExample() throws IOException {
        SensorReadingEvent reading = jsonMapper.readValue(readContract("sensor-reading.json"), SensorReadingEvent.class);
        reading.validate();
        assertThat(reading.eventId()).isEqualTo(UUID.fromString("c4e8a2f6-0b1d-4e3f-8a5c-7d9e1f3a5b01"));
        assertThat(reading.eventType()).isEqualTo("SENSOR_READING");
        assertThat(reading.roomId()).isEqualTo(UUID.fromString("00000000-0000-4000-a000-000000000101"));
        assertThat(reading.peopleCount()).isEqualTo(74);
    }

    @Test
    void ignoresUnknownFieldsPerEventContract() {
        String json = """
                {
                  "eventId": "c4e8a2f6-0b1d-4e3f-8a5c-7d9e1f3a5b99",
                  "eventType": "SENSOR_READING",
                  "timestamp": "2026-12-09T10:02:30Z",
                  "roomId": "00000000-0000-4000-a000-000000000101",
                  "peopleCount": 12,
                  "extraProducerField": "ignored"
                }
                """;
        SensorReadingEvent reading = jsonMapper.readValue(json, SensorReadingEvent.class);
        reading.validate();
        assertThat(reading.peopleCount()).isEqualTo(12);
    }

    @Test
    void rejectsInvalidPayloads() {
        var missingRoom = new RoomEvent(UUID.randomUUID(), RoomEventType.ROOM_CREATED, Instant.now(), null);
        assertThatThrownBy(missingRoom::validate).isInstanceOf(InvalidEventException.class);

        var negativeCount = new SensorReadingEvent(
                UUID.randomUUID(), "SENSOR_READING", Instant.now(), UUID.randomUUID(), -1);
        assertThatThrownBy(negativeCount::validate).isInstanceOf(InvalidEventException.class);
    }

    static String readContract(String filename) throws IOException {
        Path fromModule = Path.of("../contracts/events", filename);
        Path path = Files.exists(fromModule) ? fromModule : Path.of("contracts/events", filename);
        return Files.readString(path);
    }
}

package it.lap.roomflow.booking.booking;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * A reservation of one room for {@code [startAt, endAt)} (GLOSSARY.md: booking). Status changes go through
 * conditional updates in {@link BookingRepository}, never through this entity, so that concurrent writers
 * (API, readings consumer, no-show sweep) cannot overwrite each other (docs/services/booking.md#check-in-and-no-show).
 */
@Entity
@Table(name = "booking")
public class Booking {

    @Id
    @GeneratedValue
    private UUID id;

    private UUID roomId;

    private String organizer;

    private String title;

    private Instant startAt;

    private Instant endAt;

    private int expectedAttendees;

    @Enumerated(EnumType.STRING)
    private BookingStatus status;

    private Instant createdAt;

    private Instant updatedAt;

    protected Booking() {
    }

    Booking(UUID roomId, String organizer, String title, Instant startAt, Instant endAt, int expectedAttendees,
            Instant createdAt) {
        this.roomId = roomId;
        this.organizer = organizer;
        this.title = title;
        this.startAt = startAt;
        this.endAt = endAt;
        this.expectedAttendees = expectedAttendees;
        this.status = BookingStatus.CONFIRMED;
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getRoomId() {
        return roomId;
    }

    public String getOrganizer() {
        return organizer;
    }

    public String getTitle() {
        return title;
    }

    public Instant getStartAt() {
        return startAt;
    }

    public Instant getEndAt() {
        return endAt;
    }

    public int getExpectedAttendees() {
        return expectedAttendees;
    }

    public BookingStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}

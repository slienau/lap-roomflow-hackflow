package it.lap.roomflow.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import it.lap.roomflow.booking.room.RoomReplicaRepository;
import jakarta.validation.Validation;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The validation rules of docs/services/booking.md#api that depend on time and on the room replica. */
class BookingServiceTests {

    private static final Instant NOW = Instant.parse("2026-12-09T09:00:00Z");
    private static final UUID ROOM = UUID.fromString("00000000-0000-4000-a000-000000000101");
    private static final UUID BOOKING = UUID.fromString("7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d");

    private final BookingRepository bookings = mock(BookingRepository.class);
    private final RoomReplicaRepository rooms = mock(RoomReplicaRepository.class);
    private final BookingService service = new BookingService(bookings, rooms,
            Validation.buildDefaultValidatorFactory().getValidator(), Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void roomExists() {
        when(rooms.existsByIdAndDeletedFalse(ROOM)).thenReturn(true);
        when(bookings.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void acceptsStartUpToOneMinuteInThePast() {
        Booking booking = service.create(request(NOW.minusSeconds(60), NOW.plus(Duration.ofHours(1))));

        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(booking.getCreatedAt()).isEqualTo(NOW);
    }

    @Test
    void rejectsStartMoreThanOneMinuteInThePast() {
        assertThatThrownBy(() -> service.create(request(NOW.minusSeconds(61), NOW.plus(Duration.ofHours(1)))))
                .isInstanceOfSatisfying(InvalidBookingException.class, ex -> assertThat(ex.getViolations())
                        .extracting(FieldViolation::field).containsExactly("start"));
        verify(bookings, never()).save(any());
    }

    @Test
    void rejectsEndNotAfterStart() {
        Instant start = NOW.plus(Duration.ofHours(1));

        assertThatThrownBy(() -> service.create(request(start, start)))
                .isInstanceOfSatisfying(InvalidBookingException.class, ex -> assertThat(ex.getViolations())
                        .extracting(FieldViolation::field).containsExactly("end"));
    }

    @Test
    void reportsEveryViolationAtOnce() {
        Instant start = NOW.minus(Duration.ofHours(1));

        assertThatThrownBy(() -> service.create(request(start, start.minusSeconds(1))))
                .isInstanceOfSatisfying(InvalidBookingException.class, ex -> assertThat(ex.getViolations())
                        .extracting(FieldViolation::field).containsExactlyInAnyOrder("start", "end"));
    }

    @Test
    void rejectsUnknownOrDeletedRoom() {
        when(rooms.existsByIdAndDeletedFalse(ROOM)).thenReturn(false);

        assertThatThrownBy(() -> service.create(request(NOW.plus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(2)))))
                .isInstanceOfSatisfying(InvalidBookingException.class, ex -> {
                    assertThat(ex.isUnknownRoom()).isTrue();
                    assertThat(ex.getViolations()).extracting(FieldViolation::field).containsExactly("roomId");
                });
        verify(bookings, never()).save(any());
    }

    @Test
    void reportsFieldConstraintsTimesAndRoomInOnePass() {
        when(rooms.existsByIdAndDeletedFalse(ROOM)).thenReturn(false);
        Instant start = NOW.minus(Duration.ofHours(1));
        BookingRequest request = new BookingRequest(ROOM, "not-an-email", " ", start, start.minusSeconds(1), 0);

        assertThatThrownBy(() -> service.create(request))
                .isInstanceOfSatisfying(InvalidBookingException.class, ex -> {
                    assertThat(ex.getViolations()).extracting(FieldViolation::field).containsExactlyInAnyOrder(
                            "organizer", "title", "expectedAttendees", "start", "end", "roomId");
                    assertThat(ex.isUnknownRoom()).isTrue();
                });
    }

    @Test
    void rejectsStatusOtherThanConfirmedOnUpdate() {
        Instant start = NOW.plus(Duration.ofHours(1));
        Instant end = NOW.plus(Duration.ofHours(2));
        existingBooking(start, end);
        BookingUpdateRequest request = new BookingUpdateRequest(ROOM, "ada.lovelace@campus.example", "Lecture", start,
                end, 10, BookingStatus.NO_SHOW);

        assertThatThrownBy(() -> service.update(BOOKING, request))
                .isInstanceOfSatisfying(InvalidBookingException.class, ex -> assertThat(ex.getViolations())
                        .extracting(FieldViolation::field).containsExactly("status"));
    }

    @Test
    void keepsUnchangedStartOfOngoingBookingOnUpdate() {
        Instant start = NOW.minus(Duration.ofMinutes(30));
        Instant end = NOW.plus(Duration.ofMinutes(30));
        existingBooking(start, end);
        when(bookings.updateConfirmed(eq(BOOKING), anyString(), anyString(), any(), any(), anyInt(), any()))
                .thenReturn(1);

        service.update(BOOKING, update(ROOM, start, end.plus(Duration.ofMinutes(15))));

        verify(bookings).updateConfirmed(BOOKING, "ada.lovelace@campus.example", "Lecture", start,
                end.plus(Duration.ofMinutes(15)), 10, NOW);
    }

    @Test
    void rejectsChangedStartInThePastOnUpdate() {
        Instant start = NOW.minus(Duration.ofMinutes(30));
        Instant end = NOW.plus(Duration.ofMinutes(30));
        existingBooking(start, end);

        assertThatThrownBy(() -> service.update(BOOKING, update(ROOM, start.minusSeconds(60), end)))
                .isInstanceOfSatisfying(InvalidBookingException.class, ex -> assertThat(ex.getViolations())
                        .extracting(FieldViolation::field).containsExactly("start"));
    }

    @Test
    void rejectsDifferentRoomOnUpdate() {
        Instant start = NOW.plus(Duration.ofHours(1));
        Instant end = NOW.plus(Duration.ofHours(2));
        existingBooking(start, end);

        assertThatThrownBy(() -> service.update(BOOKING, update(UUID.randomUUID(), start, end)))
                .isInstanceOfSatisfying(InvalidBookingException.class, ex -> assertThat(ex.getViolations())
                        .extracting(FieldViolation::field).containsExactly("roomId"));
        verify(bookings, never()).updateConfirmed(any(), any(), any(), any(), any(), anyInt(), any());
    }

    @Test
    void rejectsUpdateWhenBookingLeftConfirmedMeanwhile() {
        Instant start = NOW.plus(Duration.ofHours(1));
        Instant end = NOW.plus(Duration.ofHours(2));
        existingBooking(start, end);
        // A reading or the sweep changed the status between the read and the conditional update.
        when(bookings.updateConfirmed(eq(BOOKING), anyString(), anyString(), any(), any(), anyInt(), any()))
                .thenReturn(0);

        assertThatThrownBy(() -> service.update(BOOKING, update(ROOM, start, end)))
                .isInstanceOf(IllegalStatusTransitionException.class);
    }

    @Test
    void rejectsCancelWhenBookingLeftConfirmedMeanwhile() {
        existingBooking(NOW.plus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(2)));
        when(bookings.existsById(BOOKING)).thenReturn(true);
        when(bookings.cancelConfirmed(BOOKING, NOW)).thenReturn(0);

        assertThatThrownBy(() -> service.cancel(BOOKING)).isInstanceOf(IllegalStatusTransitionException.class);
    }

    @Test
    void rejectsUnknownBooking() {
        when(bookings.existsById(BOOKING)).thenReturn(false);

        assertThatThrownBy(() -> service.cancel(BOOKING)).isInstanceOf(BookingNotFoundException.class);
    }

    private void existingBooking(Instant start, Instant end) {
        Booking booking = new Booking(ROOM, "ada.lovelace@campus.example", "Lecture", start, end, 10,
                NOW.minus(Duration.ofDays(1)));
        when(bookings.findById(BOOKING)).thenReturn(Optional.of(booking));
    }

    private static BookingRequest request(Instant start, Instant end) {
        return new BookingRequest(ROOM, "ada.lovelace@campus.example", "Lecture", start, end, 10);
    }

    private static BookingUpdateRequest update(UUID roomId, Instant start, Instant end) {
        return new BookingUpdateRequest(roomId, "ada.lovelace@campus.example", "Lecture", start, end, 10, null);
    }
}

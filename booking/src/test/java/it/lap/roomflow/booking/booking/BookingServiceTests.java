package it.lap.roomflow.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import it.lap.roomflow.booking.room.RoomReplica;
import it.lap.roomflow.booking.room.RoomReplicaRepository;
import jakarta.validation.Validation;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * The validation rules of docs/services/booking.md#api that depend on time and on the room replica, and the order of
 * the business-rule checks. The overlap itself is a query; BookingRulesTests covers it against PostgreSQL.
 */
class BookingServiceTests {

    private static final Instant NOW = Instant.parse("2026-12-09T09:00:00Z");
    private static final UUID ROOM = UUID.fromString("00000000-0000-4000-a000-000000000101");
    private static final UUID BOOKING = UUID.fromString("7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d");
    private static final UUID OTHER_BOOKING = UUID.fromString("5c1d2e3f-4a5b-4c6d-8e7f-0a1b2c3d4e5f");
    private static final int CAPACITY = 20;

    private final BookingRepository bookings = mock(BookingRepository.class);
    private final RoomReplicaRepository rooms = mock(RoomReplicaRepository.class);
    private final BookingEvents events = mock(BookingEvents.class);
    private final BookingService service = new BookingService(bookings, rooms, events,
            Validation.buildDefaultValidatorFactory().getValidator(), Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void roomExists() {
        RoomReplica room = mock(RoomReplica.class);
        when(room.getId()).thenReturn(ROOM);
        when(room.getName()).thenReturn("A-101");
        when(room.getCapacity()).thenReturn(CAPACITY);
        when(rooms.findBookableForUpdate(ROOM)).thenReturn(Optional.of(room));
        when(bookings.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void acceptsStartUpToOneMinuteInThePast() {
        Booking booking = service.create(request(NOW.minusSeconds(60), NOW.plus(Duration.ofHours(1))));

        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(booking.getCreatedAt()).isEqualTo(NOW);
        verify(events).publish(BookingEventType.BOOKING_CREATED, booking, null);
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
        when(rooms.findBookableForUpdate(ROOM)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(request(NOW.plus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(2)))))
                .isInstanceOfSatisfying(InvalidBookingException.class, ex -> {
                    assertThat(ex.isUnknownRoom()).isTrue();
                    assertThat(ex.getViolations()).extracting(FieldViolation::field).containsExactly("roomId");
                });
        verify(bookings, never()).save(any());
    }

    @Test
    void reportsFieldConstraintsTimesAndRoomInOnePass() {
        when(rooms.findBookableForUpdate(ROOM)).thenReturn(Optional.empty());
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
        verifyNoInteractions(events);
    }

    @Test
    void rejectsCancelWhenBookingLeftConfirmedMeanwhile() {
        existingBooking(NOW.plus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(2)));
        when(bookings.existsById(BOOKING)).thenReturn(true);
        when(bookings.cancelConfirmed(BOOKING, NOW)).thenReturn(0);

        assertThatThrownBy(() -> service.cancel(BOOKING)).isInstanceOf(IllegalStatusTransitionException.class);
        verifyNoInteractions(events);
    }

    @Test
    void cancelsBookingsOfDeletedRoomThatAreStillConfirmed() {
        Instant deletedAt = NOW.minus(Duration.ofMinutes(5));
        Booking cancelled = existingBooking(NOW.plus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(2)));
        when(bookings.findConfirmedEndingAfter(ROOM, deletedAt)).thenReturn(List.of(OTHER_BOOKING, BOOKING));
        // OTHER_BOOKING was checked in between the query and the conditional update.
        when(bookings.cancelConfirmed(OTHER_BOOKING, NOW)).thenReturn(0);
        when(bookings.cancelConfirmed(BOOKING, NOW)).thenReturn(1);

        service.cancelForDeletedRoom(ROOM, deletedAt);

        verify(events).publish(BookingEventType.BOOKING_CANCELLED, cancelled, CancellationReason.ROOM_DELETED);
        verify(events, never()).publish(eq(BookingEventType.BOOKING_CANCELLED),
                argThat(booking -> OTHER_BOOKING.equals(booking.getId())), any());
    }

    @Test
    void checksCapacityBeforeOverlap() {
        Instant start = NOW.plus(Duration.ofHours(1));
        Instant end = NOW.plus(Duration.ofHours(2));
        when(bookings.findActiveOverlapping(ROOM, start, end)).thenReturn(List.of(booking(OTHER_BOOKING, start, end)));
        BookingRequest request = new BookingRequest(ROOM, "ada.lovelace@campus.example", "Lecture", start, end,
                CAPACITY + 1);

        assertThatThrownBy(() -> service.create(request)).isInstanceOf(CapacityExceededException.class);
        verify(bookings, never()).save(any());
    }

    @Test
    void rejectsOverlapWithoutSaving() {
        Instant start = NOW.plus(Duration.ofHours(1));
        Instant end = NOW.plus(Duration.ofHours(2));
        when(bookings.findActiveOverlapping(ROOM, start, end)).thenReturn(List.of(booking(OTHER_BOOKING, start, end)));

        assertThatThrownBy(() -> service.create(request(start, end)))
                .isInstanceOf(BookingOverlapException.class)
                .hasMessageContaining(OTHER_BOOKING.toString());
        verify(bookings, never()).save(any());
        verifyNoInteractions(events);
    }

    @Test
    void ignoresTheBookingItselfOnUpdate() {
        Instant start = NOW.plus(Duration.ofHours(1));
        Instant end = NOW.plus(Duration.ofHours(2));
        Booking booking = existingBooking(start, end);
        Instant later = end.plus(Duration.ofMinutes(30));
        when(bookings.findActiveOverlapping(ROOM, start, later)).thenReturn(List.of(booking));
        when(bookings.updateConfirmed(eq(BOOKING), anyString(), anyString(), any(), any(), anyInt(), any()))
                .thenReturn(1);

        service.update(BOOKING, update(ROOM, start, later));

        verify(bookings).updateConfirmed(BOOKING, "ada.lovelace@campus.example", "Lecture", start, later, 10, NOW);
    }

    @Test
    void rejectsUpdateOverlappingAnotherBooking() {
        Instant start = NOW.plus(Duration.ofHours(1));
        Instant end = NOW.plus(Duration.ofHours(2));
        Booking booking = existingBooking(start, end);
        when(bookings.findActiveOverlapping(ROOM, start, end))
                .thenReturn(List.of(booking, booking(OTHER_BOOKING, end.minusSeconds(60), end)));

        assertThatThrownBy(() -> service.update(BOOKING, update(ROOM, start, end)))
                .isInstanceOf(BookingOverlapException.class)
                .hasMessageContaining(OTHER_BOOKING.toString());
        verify(bookings, never()).updateConfirmed(any(), any(), any(), any(), any(), anyInt(), any());
    }

    @Test
    void rejectsUnknownBooking() {
        when(bookings.existsById(BOOKING)).thenReturn(false);

        assertThatThrownBy(() -> service.cancel(BOOKING)).isInstanceOf(BookingNotFoundException.class);
    }

    private Booking existingBooking(Instant start, Instant end) {
        Booking booking = booking(BOOKING, start, end);
        when(bookings.findById(BOOKING)).thenReturn(Optional.of(booking));
        return booking;
    }

    private static Booking booking(UUID id, Instant start, Instant end) {
        Booking booking = new Booking(ROOM, "ada.lovelace@campus.example", "Lecture", start, end, 10,
                NOW.minus(Duration.ofDays(1)));
        ReflectionTestUtils.setField(booking, "id", id);
        return booking;
    }

    private static BookingRequest request(Instant start, Instant end) {
        return new BookingRequest(ROOM, "ada.lovelace@campus.example", "Lecture", start, end, 10);
    }

    private static BookingUpdateRequest update(UUID roomId, Instant start, Instant end) {
        return new BookingUpdateRequest(roomId, "ada.lovelace@campus.example", "Lecture", start, end, 10, null);
    }
}

package it.lap.roomflow.booking.booking;

import it.lap.roomflow.booking.room.RoomReplicaRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates, changes and cancels bookings (docs/services/booking.md#api). Rooms are checked against the local
 * replica only; Booking never calls Catalog (spec business rule 2).
 */
@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);

    /** How far in the past a new start may lie (booking.md#api), so a request sent "now" is not rejected. */
    private static final Duration START_TOLERANCE = Duration.ofMinutes(1); // config-check: ok business rule from booking.md, not a deployment setting

    private static final Sort BY_START = Sort.by("startAt", "id");

    private final BookingRepository bookings;
    private final RoomReplicaRepository rooms;
    private final Clock clock;

    BookingService(BookingRepository bookings, RoomReplicaRepository rooms, Clock clock) {
        this.bookings = bookings;
        this.rooms = rooms;
        this.clock = clock;
    }

    /**
     * Bookings of any status, ordered by start. {@code from} and {@code to} select the bookings that overlap
     * {@code [from, to)}; each bound and the room are optional.
     */
    @Transactional(readOnly = true)
    public List<Booking> list(UUID roomId, Instant from, Instant to) {
        if (from != null && to != null && !from.isBefore(to)) {
            // [from, to) is empty; the two half-checks below would still match a booking spanning [to, from].
            return List.of();
        }
        List<Specification<Booking>> filters = new ArrayList<>();
        if (roomId != null) {
            filters.add((root, query, cb) -> cb.equal(root.get("roomId"), roomId));
        }
        if (from != null) {
            filters.add((root, query, cb) -> cb.greaterThan(root.<Instant>get("endAt"), from));
        }
        if (to != null) {
            filters.add((root, query, cb) -> cb.lessThan(root.<Instant>get("startAt"), to));
        }
        return bookings.findAll(Specification.allOf(filters), BY_START);
    }

    @Transactional(readOnly = true)
    public Booking get(UUID id) {
        return bookings.findById(id).orElseThrow(() -> new BookingNotFoundException(id));
    }

    @Transactional
    public Booking create(BookingRequest request) {
        Instant now = now();
        Instant start = toStoredPrecision(request.start());
        Instant end = toStoredPrecision(request.end());
        List<FieldViolation> violations = new ArrayList<>();
        checkInterval(start, end, true, now, violations);
        rejectIfAny(violations);
        requireBookableRoom(request.roomId());

        Booking booking = bookings.save(new Booking(request.roomId(), request.organizer(), request.title(), start, end,
                request.expectedAttendees(), now));
        log.info("Booking {} created for roomId={}", booking.getId(), booking.getRoomId());
        return booking;
    }

    /**
     * Replaces the writable fields of a {@code CONFIRMED} booking. The room cannot change: booking events are keyed
     * by {@code roomId}, so a move would split one booking's events across two partitions.
     */
    @Transactional
    public Booking update(UUID id, BookingUpdateRequest request) {
        Booking booking = get(id);
        Instant now = now();
        Instant start = toStoredPrecision(request.start());
        Instant end = toStoredPrecision(request.end());
        List<FieldViolation> violations = new ArrayList<>();
        if (!booking.getRoomId().equals(request.roomId())) {
            violations.add(new FieldViolation("roomId",
                    "must not change; to move a booking, cancel it and create a new one"));
        }
        // Only a changed start must lie in the future, so an ongoing booking can still be edited.
        checkInterval(start, end, !start.equals(booking.getStartAt()), now, violations);
        rejectIfAny(violations);
        requireConfirmed(booking);
        requireBookableRoom(booking.getRoomId());

        int changed = bookings.updateConfirmed(id, request.organizer(), request.title(), start, end,
                request.expectedAttendees(), now);
        if (changed == 0) {
            throw new IllegalStatusTransitionException(id, get(id).getStatus());
        }
        log.info("Booking {} updated", id);
        return get(id);
    }

    /** Cancels a {@code CONFIRMED} booking on the user's request; the record stays (ADR 0008). */
    @Transactional
    public Booking cancel(UUID id) {
        get(id);
        if (bookings.cancelConfirmed(id, now()) == 0) {
            throw new IllegalStatusTransitionException(id, get(id).getStatus());
        }
        log.info("Booking {} cancelled by the user", id);
        return get(id);
    }

    private void checkInterval(Instant start, Instant end, boolean startMustBeCurrent, Instant now,
            List<FieldViolation> violations) {
        if (!start.isBefore(end)) {
            violations.add(new FieldViolation("end", "must be after start"));
        }
        if (startMustBeCurrent && start.isBefore(now.minus(START_TOLERANCE))) {
            violations.add(new FieldViolation("start", "must not be more than 1 minute in the past"));
        }
    }

    private static void rejectIfAny(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new InvalidBookingException(violations);
        }
    }

    private static void requireConfirmed(Booking booking) {
        if (booking.getStatus() != BookingStatus.CONFIRMED) {
            throw new IllegalStatusTransitionException(booking.getId(), booking.getStatus());
        }
    }

    private void requireBookableRoom(UUID roomId) {
        if (!rooms.existsByIdAndDeletedFalse(roomId)) {
            throw new UnknownRoomException(roomId);
        }
    }

    private Instant now() {
        return toStoredPrecision(clock.instant());
    }

    /** PostgreSQL stores microseconds; truncating up front makes a response equal to what a later GET returns. */
    private static Instant toStoredPrecision(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }
}

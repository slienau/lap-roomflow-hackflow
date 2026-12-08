package it.lap.roomflow.booking.booking;

import it.lap.roomflow.booking.room.RoomReplicaRepository;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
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
 *
 * <p>Requests are validated here in one pass, Bean Validation included, so a 400 lists every invalid field
 * (docs/api.md#error-body) instead of reporting the clock and replica checks only after the field constraints pass.
 */
@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);

    /**
     * How far in the past a new start may lie, so a request sent "now" is not rejected. A business rule from
     * booking.md#api, not a deployment setting, hence the literal.
     */
    private static final Duration START_TOLERANCE = Duration.ofMinutes(1); // config-check: ok business rule

    private static final Sort BY_START = Sort.by("startAt", "id");

    private final BookingRepository bookings;
    private final RoomReplicaRepository rooms;
    private final Validator validator;
    private final Clock clock;

    BookingService(BookingRepository bookings, RoomReplicaRepository rooms, Validator validator, Clock clock) {
        this.bookings = bookings;
        this.rooms = rooms;
        this.validator = validator;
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
        Validation validation = new Validation(validator.validate(request));
        validation.endAfterStart(start, end);
        validation.startNotPast(start, now);
        validation.roomBookable(request.roomId());
        validation.rejectIfInvalid();

        Booking booking = bookings.save(new Booking(request.roomId(), request.organizer(), request.title(), start, end,
                request.expectedAttendees(), now));
        log.info("Booking {} created for roomId={}", booking.getId(), booking.getRoomId());
        return booking;
    }

    /**
     * Replaces the writable fields of a {@code CONFIRMED} booking; a request with {@code status = CANCELLED} goes to
     * {@link #cancel} instead. The room cannot change: booking events are keyed by {@code roomId}, so a move would
     * split one booking's events across two partitions.
     */
    @Transactional
    public Booking update(UUID id, BookingUpdateRequest request) {
        Booking booking = get(id);
        Instant now = now();
        Instant start = toStoredPrecision(request.start());
        Instant end = toStoredPrecision(request.end());
        Validation validation = new Validation(validator.validate(request));
        if (request.status() != null && request.status() != BookingStatus.CONFIRMED) {
            validation.add("status", "may only be CANCELLED, or CONFIRMED to keep the status");
        }
        if (request.roomId() != null && !request.roomId().equals(booking.getRoomId())) {
            validation.add("roomId", "must not change; to move a booking, cancel it and create a new one");
        } else if (booking.getStatus() == BookingStatus.CONFIRMED) {
            // A booking that can no longer change gets 409 below, not UNKNOWN_ROOM for a room the client did not pick.
            validation.roomBookable(booking.getRoomId());
        }
        validation.endAfterStart(start, end);
        // Only a changed start must lie in the future, so an ongoing booking can still be edited.
        if (start != null && !start.equals(booking.getStartAt())) {
            validation.startNotPast(start, now);
        }
        validation.rejectIfInvalid();
        requireConfirmed(booking);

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
        requireExists(id);
        if (bookings.cancelConfirmed(id, now()) == 0) {
            throw new IllegalStatusTransitionException(id, get(id).getStatus());
        }
        log.info("Booking {} cancelled by the user", id);
        return get(id);
    }

    private void requireExists(UUID id) {
        if (!bookings.existsById(id)) {
            throw new BookingNotFoundException(id);
        }
    }

    private static void requireConfirmed(Booking booking) {
        if (booking.getStatus() != BookingStatus.CONFIRMED) {
            throw new IllegalStatusTransitionException(booking.getId(), booking.getStatus());
        }
    }

    private Instant now() {
        return toStoredPrecision(clock.instant());
    }

    /** PostgreSQL stores microseconds; truncating up front makes a response equal to what a later GET returns. */
    private static Instant toStoredPrecision(Instant instant) {
        return instant == null ? null : instant.truncatedTo(ChronoUnit.MICROS);
    }

    /** Collects every violation of one request; checks skip fields that are missing (Bean Validation reports them). */
    private final class Validation {

        private final List<FieldViolation> violations = new ArrayList<>();
        private UUID unknownRoomId;

        Validation(Iterable<? extends ConstraintViolation<?>> constraintViolations) {
            constraintViolations.forEach(violation ->
                    add(violation.getPropertyPath().toString(), violation.getMessage()));
        }

        void add(String field, String message) {
            violations.add(new FieldViolation(field, message));
        }

        void endAfterStart(Instant start, Instant end) {
            if (start != null && end != null && !start.isBefore(end)) {
                add("end", "must be after start");
            }
        }

        void startNotPast(Instant start, Instant now) {
            if (start != null && start.isBefore(now.minus(START_TOLERANCE))) {
                add("start", "must not be more than 1 minute in the past");
            }
        }

        void roomBookable(UUID roomId) {
            if (roomId != null && !rooms.existsByIdAndDeletedFalse(roomId)) {
                unknownRoomId = roomId;
                add("roomId", "must be an existing room");
            }
        }

        void rejectIfInvalid() {
            if (!violations.isEmpty()) {
                throw new InvalidBookingException(violations, unknownRoomId);
            }
        }
    }
}

package it.lap.roomflow.booking.booking;

import it.lap.roomflow.booking.room.RoomReplica;
import it.lap.roomflow.booking.room.RoomReplicaRepository;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates, changes and cancels bookings (docs/services/booking.md#api). Rooms are checked against the local
 * replica only; Booking never calls Catalog (spec business rule 2).
 *
 * <p>Requests are validated here in one pass, Bean Validation included, so a 400 lists every invalid field
 * (docs/api.md#error-body) instead of reporting the clock and replica checks only after the field constraints pass.
 * Only a valid request is checked against the business rules, in this order, and the first one broken is the 409:
 * {@code ILLEGAL_STATUS_TRANSITION} (PUT only), {@code CAPACITY_EXCEEDED}, {@code BOOKING_OVERLAP}.
 *
 * <p>Creating or changing a booking locks the room's replica row first, so the bookings of one room are checked and
 * written one request at a time (docs/services/booking.md#api, Concurrency). Lock order is room first, then booking.
 *
 * <p>Each successful change writes exactly one booking event to the outbox in the same transaction, after the
 * statement that inserted or conditionally updated the booking; a rejected request writes none.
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
    private final BookingEvents events;
    private final Validator validator;
    private final Clock clock;

    BookingService(BookingRepository bookings, RoomReplicaRepository rooms, BookingEvents events, Validator validator,
            Clock clock) {
        this.bookings = bookings;
        this.rooms = rooms;
        this.events = events;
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
        checkBusinessRules(validation.room(), start, end, request.expectedAttendees(), null);

        Booking booking = bookings.save(new Booking(request.roomId(), request.organizer(), request.title(), start, end,
                request.expectedAttendees(), now));
        events.publish(BookingEventType.BOOKING_CREATED, booking, null);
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
        // PUT replaces the whole booking, so even an unchanged one must fit the room's current capacity.
        checkBusinessRules(validation.room(), start, end, request.expectedAttendees(), id);

        int changed = bookings.updateConfirmed(id, request.organizer(), request.title(), start, end,
                request.expectedAttendees(), now);
        if (changed == 0) {
            throw new IllegalStatusTransitionException(id, get(id).getStatus());
        }
        // Every successful PUT publishes one BOOKING_UPDATED, even if no field changed (booking.md#events).
        Booking updated = get(id);
        events.publish(BookingEventType.BOOKING_UPDATED, updated, null);
        log.info("Booking {} updated", id);
        return updated;
    }

    /** Cancels a {@code CONFIRMED} booking on the user's request; the record stays (ADR 0008). */
    @Transactional
    public Booking cancel(UUID id) {
        requireExists(id);
        if (bookings.cancelConfirmed(id, now()) == 0) {
            throw new IllegalStatusTransitionException(id, get(id).getStatus());
        }
        Booking cancelled = get(id);
        events.publish(BookingEventType.BOOKING_CANCELLED, cancelled, CancellationReason.USER);
        log.info("Booking {} cancelled by the user", id);
        return cancelled;
    }

    /**
     * Cancels every {@code CONFIRMED} booking of a deleted room that ends after {@code deletedAt}, the
     * {@code ROOM_DELETED} event's timestamp, with one {@code BOOKING_CANCELLED} ({@code reason = ROOM_DELETED}) each
     * (docs/services/booking.md#events). The cut-off is the event's time, not the processing time, so a late consumer
     * cancels the same bookings; the events still carry the processing time as {@code timestamp} (the bookings'
     * {@code updated_at}), like every other booking event. {@code CHECKED_IN}, {@code NO_SHOW}, cancelled and ended
     * bookings stay as they are.
     *
     * <p>Runs only inside the {@code catalog.rooms} consumer's transaction ({@code MANDATORY}), which has already
     * written and so locked the room row: lock order room, then booking. A booking that left {@code CONFIRMED}
     * meanwhile (e.g. checked in) is skipped, so every booking gets at most one status event.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void cancelForDeletedRoom(UUID roomId, Instant deletedAt) {
        Instant now = now();
        int cancelled = 0;
        for (UUID id : bookings.findConfirmedEndingAfter(roomId, deletedAt)) {
            if (bookings.cancelConfirmed(id, now) == 0) {
                log.debug("Booking {} left CONFIRMED meanwhile; not cancelled for deleted roomId={}", id, roomId);
                continue;
            }
            events.publish(BookingEventType.BOOKING_CANCELLED, get(id), CancellationReason.ROOM_DELETED);
            cancelled++;
        }
        log.info("Cancelled {} booking(s) of deleted roomId={}", cancelled, roomId);
    }

    /**
     * Capacity, then overlap with every other active booking of the room ({@code bookingId} is the booking being
     * changed, or null). Runs after {@link Validation#roomBookable} locked the room row: the overlap query is a
     * statement of its own after the lock, so under READ COMMITTED it sees the booking of a request that held the
     * lock before and committed.
     */
    private void checkBusinessRules(RoomReplica room, Instant start, Instant end, int expectedAttendees,
            UUID bookingId) {
        if (expectedAttendees > room.getCapacity()) {
            throw new CapacityExceededException(room, expectedAttendees);
        }
        Optional<Booking> conflicting = bookings.findActiveOverlapping(room.getId(), start, end).stream()
                .filter(other -> !other.getId().equals(bookingId))
                .findFirst();
        if (conflicting.isPresent()) {
            throw new BookingOverlapException(room, conflicting.get());
        }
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
        private RoomReplica room;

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

        /** Looks the room up and locks its row until the transaction ends (lock order: room, then booking). */
        void roomBookable(UUID roomId) {
            if (roomId == null) {
                return;
            }
            rooms.findBookableForUpdate(roomId).ifPresentOrElse(found -> room = found, () -> {
                unknownRoomId = roomId;
                add("roomId", "must be an existing room");
            });
        }

        /** The locked room; only after {@link #roomBookable} found it and {@link #rejectIfInvalid} passed. */
        RoomReplica room() {
            if (room == null) {
                throw new IllegalStateException("The room was not looked up");
            }
            return room;
        }

        void rejectIfInvalid() {
            if (!violations.isEmpty()) {
                throw new InvalidBookingException(violations, unknownRoomId);
            }
        }
    }
}

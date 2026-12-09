package it.lap.roomflow.booking.booking;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Check-in from sensor readings (docs/services/booking.md#check-in-and-no-show, ADR 0005). A reading with people in
 * the check-in window {@code [start, min(start + CHECKIN_WINDOW, end))} of a {@code CONFIRMED} booking of the room
 * sets it {@code CHECKED_IN}. Readings before {@code start} never count, and the window never extends past
 * {@code end}, so people arriving for a back-to-back booking cannot check in the previous one.
 */
@Component
public class BookingCheckIns {

    private static final Logger log = LoggerFactory.getLogger(BookingCheckIns.class);

    private final BookingRepository bookings;
    private final BookingEvents events;
    private final Clock clock;
    private final Duration checkInWindow;

    BookingCheckIns(BookingRepository bookings, BookingEvents events, Clock clock,
                    @Value("${roomflow.checkin-window}") Duration checkInWindow) {
        this.bookings = bookings;
        this.events = events;
        this.clock = clock;
        this.checkInWindow = checkInWindow;
    }

    /**
     * Checks in every {@code CONFIRMED} booking of the room whose window contains {@code readingAt} (at most one,
     * since active bookings of a room do not overlap). Each check-in is a conditional update that repeats the window
     * condition, so a booking that a concurrent {@code PUT} moved, or that someone else changed first, is skipped;
     * only the writer that made the transition publishes {@code BOOKING_CHECKED_IN} (one transition per booking).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void checkIn(UUID roomId, Instant readingAt) {
        Instant windowOpenedAfter = readingAt.minus(checkInWindow);
        for (UUID id : bookings.findCheckInCandidates(roomId, readingAt, windowOpenedAfter)) {
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            if (bookings.checkInConfirmed(id, readingAt, windowOpenedAfter, now) == 1) {
                Booking checkedIn = bookings.findById(id).orElseThrow();
                events.publish(BookingEventType.BOOKING_CHECKED_IN, checkedIn, null);
                log.info("Booking {} checked in by a reading at {} in room {}", id, readingAt, roomId);
            }
        }
    }
}

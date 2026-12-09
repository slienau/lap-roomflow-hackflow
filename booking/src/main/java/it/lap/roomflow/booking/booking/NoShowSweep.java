package it.lap.roomflow.booking.booking;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Turns {@code CONFIRMED} bookings into {@code NO_SHOW} once their check-in window has passed without a check-in
 * (docs/services/booking.md#check-in-and-no-show, ADR 0005). A booking is due when its window end
 * {@code W = min(start + CHECKIN_WINDOW, end)} has passed and the readings consumer has processed a reading of the
 * room at or after {@code W}: readings of one room arrive in order, so every reading inside the window has been
 * applied by then and a lagging consumer never causes a wrong {@code NO_SHOW}. Without such a reading (simulator
 * down), the booking is due at {@code W + NO_SHOW_GRACE}.
 */
@Component
public class NoShowSweep {

    private static final Logger log = LoggerFactory.getLogger(NoShowSweep.class);

    /** Bookings handled per query; a run keeps querying until none is due. */
    private static final int BATCH = 100;

    private final BookingRepository bookings;
    private final BookingEvents events;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final double windowSeconds;
    private final double graceSeconds;

    NoShowSweep(BookingRepository bookings, BookingEvents events, TransactionTemplate transactions, Clock clock,
                @Value("${roomflow.checkin-window}") Duration checkInWindow,
                @Value("${roomflow.no-show.grace}") Duration grace) {
        this.bookings = bookings;
        this.events = events;
        this.transactions = transactions;
        this.clock = clock;
        this.windowSeconds = seconds(checkInWindow);
        this.graceSeconds = seconds(grace);
    }

    /**
     * Marks every due booking. The initial delay equals the interval, so a test that sets a long interval and calls
     * {@link #sweep(Instant)} itself never races a scheduled run.
     */
    @Scheduled(initialDelayString = "${roomflow.no-show.sweep-interval}",
            fixedDelayString = "${roomflow.no-show.sweep-interval}")
    public void sweep() {
        sweep(clock.instant().truncatedTo(ChronoUnit.MICROS));
    }

    /**
     * Marks every booking due at {@code now}, each in its own transaction, so one failure does not undo the others.
     * Returns the number of bookings marked.
     */
    public int sweep(Instant now) {
        int marked = 0;
        List<UUID> due = bookings.findNoShowCandidates(now, windowSeconds, graceSeconds, BATCH);
        while (!due.isEmpty()) {
            int markedInBatch = 0;
            for (UUID id : due) {
                if (Boolean.TRUE.equals(transactions.execute(status -> markNoShow(id, now)))) {
                    markedInBatch++;
                }
            }
            marked += markedInBatch;
            // Candidates that someone else changed meanwhile are no longer due; stop if nothing in the batch moved,
            // so a booking that keeps failing the update cannot loop this run.
            if (markedInBatch == 0) {
                break;
            }
            due = bookings.findNoShowCandidates(now, windowSeconds, graceSeconds, BATCH);
        }
        return marked;
    }

    /** The conditional update, and the event only for the writer that made the transition (one per booking). */
    private boolean markNoShow(UUID id, Instant now) {
        if (bookings.markNoShow(id, now, windowSeconds, graceSeconds) != 1) {
            return false;
        }
        Booking noShow = bookings.findById(id).orElseThrow();
        events.publish(BookingEventType.BOOKING_NO_SHOW, noShow, null);
        log.info("Booking {} in room {} marked NO_SHOW", id, noShow.getRoomId());
        return true;
    }

    private static double seconds(Duration duration) {
        return duration.toNanos() / 1_000_000_000.0;
    }
}

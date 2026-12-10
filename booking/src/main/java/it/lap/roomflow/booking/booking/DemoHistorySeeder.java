package it.lap.roomflow.booking.booking;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Seeds the demo history once, at the first start of a fresh database (docs/services/booking.md#demo-history): the
 * bookings of {@link DemoHistoryPlan}, each living the life a real booking would have had. It is created
 * ({@code BOOKING_CREATED} at its {@code createdAt}), then checked in by a reading early in its window
 * ({@code BOOKING_CHECKED_IN}) or marked a no-show once its window and grace have passed ({@code BOOKING_NO_SHOW}).
 * The status changes go through the same conditional updates as live ones, and every event is written by
 * {@link BookingEvents}, so the outbox relay publishes exactly the payloads a real booking produces. Events are
 * written in the order of their timestamps.
 *
 * <p>Runs in one transaction, guarded by the {@code demo_history} marker row: a restart, or a database that already
 * has bookings, adds nothing. Off with {@code DEMO_HISTORY_ENABLED=false}.
 */
@Component
class DemoHistorySeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoHistorySeeder.class);

    /** A seeded booking is checked in at most this long after its start, as by the simulator's first readings. */
    private static final Duration LATEST_CHECK_IN = Duration.ofMinutes(1); // config-check: ok shape of the demo data

    private final BookingRepository bookings;
    private final BookingEvents events;
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final boolean enabled;
    private final Duration checkInWindow;
    private final Duration grace;

    DemoHistorySeeder(BookingRepository bookings, BookingEvents events, JdbcClient jdbc,
                      TransactionTemplate transactions, Clock clock,
                      @Value("${roomflow.demo-history.enabled}") boolean enabled,
                      @Value("${roomflow.checkin-window}") Duration checkInWindow,
                      @Value("${roomflow.no-show.grace}") Duration grace) {
        this.bookings = bookings;
        this.events = events;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.clock = clock;
        this.enabled = enabled;
        this.checkInWindow = checkInWindow;
        this.grace = grace;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (enabled) {
            seed();
        }
    }

    /** Seeds unless the marker exists; returns the number of bookings inserted. */
    int seed() {
        return seed(clock.instant());
    }

    /** {@link #seed()} with the history ending the day before {@code now}; tests pass a fixed instant. */
    int seed(Instant now) {
        Integer seeded = transactions.execute(status -> seedOnce(now.truncatedTo(ChronoUnit.SECONDS)));
        return seeded == null ? 0 : seeded;
    }

    private int seedOnce(Instant now) {
        int claimed = jdbc.sql("""
                        INSERT INTO demo_history (id, seeded_at, bookings) VALUES (true, :now, 0)
                        ON CONFLICT (id) DO NOTHING
                        """)
                .param("now", Timestamp.from(now))
                .update();
        if (claimed == 0) {
            log.debug("Demo history already seeded; nothing to do");
            return 0;
        }
        if (bookings.count() > 0) {
            log.info("Demo history skipped: the database already has bookings");
            return 0;
        }
        List<DemoHistoryPlan.Entry> plan = DemoHistoryPlan.plan(now);
        Map<DemoHistoryPlan.Entry, UUID> ids = new HashMap<>();
        for (Step step : steps(plan)) {
            DemoHistoryPlan.Entry entry = step.entry();
            if (step.creation()) {
                Booking booking = bookings.save(new Booking(entry.roomId(), entry.organizer(), entry.title(),
                        entry.start(), entry.end(), entry.expectedAttendees(), entry.createdAt()));
                events.publish(BookingEventType.BOOKING_CREATED, booking, null);
                ids.put(entry, booking.getId());
            } else {
                decide(ids.get(entry), entry);
            }
        }
        jdbc.sql("UPDATE demo_history SET bookings = :bookings").param("bookings", plan.size()).update();
        log.info("Demo history seeded: {} bookings over the last {} days", plan.size(), DemoHistoryPlan.DAYS);
        return plan.size();
    }

    /** The check-in or no-show of one booking, with the conditional updates the live paths use. */
    private void decide(UUID id, DemoHistoryPlan.Entry entry) {
        Instant at = decidedAt(entry);
        int changed;
        BookingEventType type;
        if (entry.attended()) {
            changed = bookings.checkInConfirmed(id, at, at.minus(checkInWindow), at);
            type = BookingEventType.BOOKING_CHECKED_IN;
        } else {
            changed = bookings.markNoShow(id, at, seconds(checkInWindow), seconds(grace));
            type = BookingEventType.BOOKING_NO_SHOW;
        }
        if (changed != 1) {
            throw new IllegalStateException("Demo history booking " + id + " did not reach " + type);
        }
        events.publish(type, bookings.findById(id).orElseThrow(), null);
    }

    /**
     * When the booking's status was decided: an attended booking by a reading early in its check-in window (half the
     * window after start, at most one minute), a no-show at its window end {@code min(start + window, end)} plus the
     * grace, as the sweep does without readings.
     */
    private Instant decidedAt(DemoHistoryPlan.Entry entry) {
        if (entry.attended()) {
            Duration offset = checkInWindow.dividedBy(2);
            return entry.start().plus(offset.compareTo(LATEST_CHECK_IN) > 0 ? LATEST_CHECK_IN : offset);
        }
        Instant windowEnd = entry.start().plus(checkInWindow);
        return (windowEnd.isBefore(entry.end()) ? windowEnd : entry.end()).plus(grace);
    }

    /** Creations and decisions of all bookings in time order; a creation comes first at equal times. */
    private List<Step> steps(List<DemoHistoryPlan.Entry> plan) {
        List<Step> steps = new ArrayList<>();
        for (DemoHistoryPlan.Entry entry : plan) {
            steps.add(new Step(entry.createdAt(), true, entry));
            steps.add(new Step(decidedAt(entry), false, entry));
        }
        steps.sort(Comparator.comparing(Step::at).thenComparing(step -> !step.creation()));
        return steps;
    }

    private record Step(Instant at, boolean creation, DemoHistoryPlan.Entry entry) {
    }

    private static double seconds(Duration duration) {
        return duration.toNanos() / 1_000_000_000.0;
    }
}

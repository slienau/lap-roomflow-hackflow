package it.lap.roomflow.simulator.reading;

import it.lap.roomflow.simulator.state.Booking;
import it.lap.roomflow.simulator.state.BookingStatus;
import it.lap.roomflow.simulator.state.Room;
import it.lap.roomflow.simulator.state.SimulationState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The historical readings of the demo history (docs/services/simulator.md#stretch-demo-history): for every booking
 * of the seeded history ({@link SimulationState#isSeededHistory}) that is {@code CHECKED_IN} and has ended, one
 * reading per
 * {@code SIMULATOR_INTERVAL} from its start for as long as the room was in use, with that past instant as timestamp
 * and the people count of the attended rule. Most bookings use their whole slot; some end early, after half to nine
 * tenths of it, so utilisation is not always 100 %. Both are decided from the booking id, like the no-show decision.
 * No-shows and other bookings get none: a real booking that has ended got live readings already.
 *
 * <p>The state is rebuilt on every start, so the readings are published again after a restart. Their
 * {@code eventId} is a name-based UUID of (roomId, timestamp), so the consumers' {@code processed_event} tables drop
 * the copies. At most {@link #MAX_USED_TIME} of use per run, as {@link #maxReadings()} readings at the configured
 * interval, so booking and analytics catch up quickly and demo step 4's check-in is not held up behind them; a
 * booking that would exceed the cap gets none. The cap is a time, so a shorter {@code SIMULATOR_INTERVAL} does not
 * silently drop history. Used only from the publishing thread.
 */
@Component
class HistoryBackfill {

    static final String MARK = "[history]";
    /** Attended time backfilled per run at most: 26,000 readings at the default {@code PT5S}. */
    static final Duration MAX_USED_TIME = Duration.ofHours(36); // config-check: ok size of the demo data
    /** Share of the history bookings that use their whole slot; the others end early. */
    static final double FULL_USE_SHARE = 0.6;

    private static final Logger log = LoggerFactory.getLogger(HistoryBackfill.class);

    private final ReadingRules rules;
    private final Duration interval;
    private final int maxReadings;
    private final Set<UUID> handled = new HashSet<>();
    private int published;

    HistoryBackfill(ReadingRules rules, @Value("${simulator.interval}") Duration interval) {
        this.rules = rules;
        this.interval = interval;
        this.maxReadings = (int) (MAX_USED_TIME.toMillis() / interval.toMillis());
    }

    /**
     * The readings of the seeded-history bookings that became due since the last call, oldest booking first.
     * A booking whose room is not known yet stays due. {@code seeded} tells the seed's bookings from live ones that
     * a user titled "... [history]": those got live readings, and backfilling them would count their use twice.
     */
    List<SensorReading> due(Collection<Booking> bookings, Function<UUID, Optional<Room>> rooms,
                            Predicate<UUID> seeded, Instant now) {
        List<Booking> newlyDue = bookings.stream()
                .filter(booking -> !handled.contains(booking.id()) && isHistory(booking) && seeded.test(booking.id())
                        && booking.status() == BookingStatus.CHECKED_IN && !booking.end().isAfter(now))
                .sorted(Comparator.comparing(Booking::start))
                .toList();
        List<SensorReading> readings = new ArrayList<>();
        for (Booking booking : newlyDue) {
            Optional<Room> room = rooms.apply(booking.roomId());
            if (room.isEmpty() || room.get().deleted()) {
                continue;
            }
            List<SensorReading> ofBooking = readingsOf(booking, room.get());
            handled.add(booking.id());
            if (published + ofBooking.size() > maxReadings) {
                log.warn("Demo history: no readings for booking {} in room {}, the cap of {} readings is reached",
                        booking.id(), booking.roomId(), maxReadings);
                continue;
            }
            published += ofBooking.size();
            readings.addAll(ofBooking);
        }
        if (!readings.isEmpty()) {
            log.info("Demo history: publishing {} historical readings ({} in this run)", readings.size(), published);
        }
        return readings;
    }

    /** One reading per interval from the start while the room was in use; the same in every run. */
    List<SensorReading> readingsOf(Booking booking, Room room) {
        SplittableRandom random = new SplittableRandom(
                booking.id().getMostSignificantBits() ^ booking.id().getLeastSignificantBits());
        Instant usedUntil = booking.end();
        if (random.nextDouble() >= FULL_USE_SHARE) {
            Duration length = Duration.between(booking.start(), booking.end());
            usedUntil = booking.start().plusMillis(Math.round(length.toMillis() * random.nextDouble(0.5, 0.9)));
        }
        List<SensorReading> readings = new ArrayList<>();
        for (Instant at = booking.start(); at.isBefore(usedUntil); at = at.plus(interval)) {
            int peopleCount = rules.peopleCount(room, List.of(booking), at, random);
            readings.add(new SensorReading(eventId(room.id(), at), SensorEventType.SENSOR_READING, at, room.id(),
                    peopleCount));
        }
        return readings;
    }

    /** The cap in readings at the configured interval. */
    int maxReadings() {
        return maxReadings;
    }

    static boolean isHistory(Booking booking) {
        return booking.title().endsWith(" " + MARK);
    }

    /** The same room and instant always give the same id, so a replay after a restart is a duplicate. */
    static UUID eventId(UUID roomId, Instant at) {
        return UUID.nameUUIDFromBytes(("roomflow-history|" + roomId + "|" + at).getBytes(StandardCharsets.UTF_8));
    }
}

package it.lap.roomflow.simulator.reading;

import it.lap.roomflow.simulator.state.Booking;
import it.lap.roomflow.simulator.state.BookingStatus;
import it.lap.roomflow.simulator.state.Room;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.random.RandomGenerator;

/** The reading rules per room and tick (docs/services/simulator.md#reading-rules-per-room-per-tick). */
@Component
public class ReadingRules {

    static final String NO_SHOW_OVERRIDE = "[no-show]";
    static final String ATTEND_OVERRIDE = "[attend]";
    private static final double PASSER_BY_PROBABILITY = 0.03;

    private final SimulatorProperties properties;

    public ReadingRules(SimulatorProperties properties) {
        this.properties = properties;
    }

    /**
     * People counted in {@code room} at {@code now}.
     *
     * @param bookings the room's bookings in any status
     * @param random   per-tick randomness; the no-show decision does not use it
     */
    public int peopleCount(Room room, Collection<Booking> bookings, Instant now, RandomGenerator random) {
        Optional<Booking> inProgress = bookings.stream()
                .filter(booking -> isInProgress(booking, now))
                .min(Comparator.comparing(Booking::start));
        if (inProgress.isEmpty()) {
            return random.nextDouble() < PASSER_BY_PROBABILITY ? random.nextInt(1, 3) : 0;
        }
        Booking booking = inProgress.get();
        // A checked-in booking has attended, even if NO_SHOW_PROBABILITY changed since (restart with a new .env).
        if (booking.status() != BookingStatus.CHECKED_IN && isNoShow(booking)) {
            return 0;
        }
        // At least 1, so the first reading after start already triggers the check-in.
        long attendees = Math.round(booking.expectedAttendees() * random.nextDouble(0.7, 1.0));
        return (int) Math.max(1, Math.min(attendees, room.capacity()));
    }

    /**
     * Decided once per booking: the same booking id always gives the same answer, in every tick and
     * after a restart, so a booking never flips between attended and no-show.
     */
    boolean isNoShow(Booking booking) {
        if (booking.title().contains(NO_SHOW_OVERRIDE)) {
            return true;
        }
        if (booking.title().contains(ATTEND_OVERRIDE)) {
            return false;
        }
        long seed = booking.id().getMostSignificantBits() ^ booking.id().getLeastSignificantBits();
        return new SplittableRandom(seed).nextDouble() < properties.noShowProbability();
    }

    private static boolean isInProgress(Booking booking, Instant now) {
        boolean active = booking.status() == BookingStatus.CONFIRMED || booking.status() == BookingStatus.CHECKED_IN;
        return active && !now.isBefore(booking.start()) && now.isBefore(booking.end());
    }
}

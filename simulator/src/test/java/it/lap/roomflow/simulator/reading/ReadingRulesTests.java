package it.lap.roomflow.simulator.reading;

import it.lap.roomflow.simulator.state.Booking;
import it.lap.roomflow.simulator.state.BookingStatus;
import it.lap.roomflow.simulator.state.Room;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.random.RandomGenerator;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReadingRulesTests {

    private static final Instant NOW = Instant.parse("2026-12-09T10:30:00Z");
    private static final Room ROOM = new Room(UUID.randomUUID(), 50, false);

    private final ReadingRules rules = new ReadingRules(new SimulatorProperties(0.2));

    @Test
    void emptyRoomIsMostlyZeroWithOccasionalPassersBy() {
        SplittableRandom random = new SplittableRandom(42);
        List<Integer> counts = IntStream.range(0, 2000)
                .mapToObj(i -> rules.peopleCount(ROOM, List.of(), NOW, random)).toList();

        assertThat(counts).allMatch(count -> count >= 0 && count <= 2);
        long passersBy = counts.stream().filter(count -> count > 0).count();
        assertThat(passersBy).isBetween(20L, 120L); // ≈ 3 % of 2000
    }

    @Test
    void attendedBookingCountsSeventyToHundredPercentOfExpected() {
        Booking booking = booking("Lecture [attend]", 40, BookingStatus.CONFIRMED);
        SplittableRandom random = new SplittableRandom(1);

        IntStream.range(0, 200).forEach(i ->
                assertThat(rules.peopleCount(ROOM, List.of(booking), NOW, random)).isBetween(28, 40));
    }

    @Test
    void attendedBookingIsCappedAtCapacity() {
        Booking booking = booking("Overbooked [attend]", 200, BookingStatus.CHECKED_IN);

        assertThat(rules.peopleCount(ROOM, List.of(booking), NOW, new SplittableRandom(1))).isEqualTo(50);
    }

    @Test
    void attendedBookingHasAtLeastOnePerson() {
        Booking booking = booking("Tiny [attend]", 1, BookingStatus.CONFIRMED);
        SplittableRandom random = new SplittableRandom(3);

        IntStream.range(0, 200).forEach(i ->
                assertThat(rules.peopleCount(ROOM, List.of(booking), NOW, random)).isEqualTo(1));
    }

    @Test
    void noShowOverrideGivesZeroForTheWholeBooking() {
        Booking booking = booking("Seminar [no-show]", 40, BookingStatus.CONFIRMED);
        SplittableRandom random = new SplittableRandom(7);

        for (Instant t = booking.start(); t.isBefore(booking.end()); t = t.plusSeconds(60)) {
            assertThat(rules.peopleCount(ROOM, List.of(booking), t, random)).isZero();
        }
    }

    @Test
    void noShowDecisionIsStablePerBookingAndNearTheConfiguredShare() {
        List<Booking> bookings = IntStream.range(0, 2000)
                .mapToObj(i -> booking("Meeting", 10, BookingStatus.CONFIRMED)).toList();

        long noShows = bookings.stream().filter(rules::isNoShow).count();
        assertThat(noShows).isBetween(320L, 480L); // ≈ 20 % of 2000
        assertThat(bookings).allMatch(b -> rules.isNoShow(b) == rules.isNoShow(copyOf(b)));
    }

    @Test
    void ignoresBookingsThatAreNotInProgress() {
        Booking cancelled = booking("Cancelled [attend]", 40, BookingStatus.CANCELLED);
        Booking later = new Booking(UUID.randomUUID(), ROOM.id(), NOW.plusSeconds(600), NOW.plusSeconds(3600),
                40, BookingStatus.CONFIRMED, "Later [attend]");
        Booking ended = new Booking(UUID.randomUUID(), ROOM.id(), NOW.minusSeconds(3600), NOW,
                40, BookingStatus.CHECKED_IN, "Ended [attend]");

        // A draw above 3 %, i.e. no passer-by.
        int count = rules.peopleCount(ROOM, List.of(cancelled, later, ended), NOW, fixedDraw(0.5));
        assertThat(count).isZero();
    }

    @Test
    void noShowBookingReadsZeroForTheRestOfItsSlot() {
        // Booking's NO_SHOW wins over the title and the seed, and the room does not fall back to passers-by.
        Booking noShow = booking("Already no-show [attend]", 40, BookingStatus.NO_SHOW);

        // A draw below 3 % would be a passer-by in an empty room.
        assertThat(rules.peopleCount(ROOM, List.of(noShow), NOW, fixedDraw(0.01))).isZero();
        assertThat(IntStream.range(0, 500).map(i -> rules.peopleCount(ROOM, List.of(noShow), NOW,
                new SplittableRandom(i)))).containsOnly(0);
    }

    @Test
    void bookingMadeInsideANoShowSlotFollowsItsOwnRule() {
        // Booking allows it: only CONFIRMED/CHECKED_IN bookings block a room.
        Booking noShow = booking("Nobody came", 40, BookingStatus.NO_SHOW);
        Booking later = new Booking(UUID.randomUUID(), ROOM.id(), NOW.minusSeconds(60), NOW.plusSeconds(1800),
                20, BookingStatus.CONFIRMED, "Booked into the free slot [attend]");

        assertThat(rules.peopleCount(ROOM, List.of(noShow, later), NOW, new SplittableRandom(3))).isPositive();
    }

    @Test
    void firstReadingAtStartAlreadyCountsPeople() {
        Booking booking = booking("Lab [attend]", 20, BookingStatus.CONFIRMED);

        assertThat(rules.peopleCount(ROOM, List.of(booking), booking.start(), new SplittableRandom(5)))
                .isPositive();
    }

    @Test
    void checkedInBookingKeepsAttendingEvenIfItWouldNowBeANoShow() {
        ReadingRules everyoneNoShow = new ReadingRules(new SimulatorProperties(1.0));
        Booking booking = booking("Meeting", 20, BookingStatus.CHECKED_IN);

        assertThat(everyoneNoShow.peopleCount(ROOM, List.of(booking), NOW, new SplittableRandom(1))).isPositive();
    }

    @Test
    void rejectsNoShowProbabilityOutsideZeroToOne() {
        assertThatThrownBy(() -> new SimulatorProperties(20))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Booking booking(String title, int expectedAttendees, BookingStatus status) {
        return new Booking(UUID.randomUUID(), ROOM.id(), NOW.minusSeconds(1800), NOW.plusSeconds(3600),
                expectedAttendees, status, title);
    }

    private static Booking copyOf(Booking b) {
        return new Booking(b.id(), b.roomId(), b.start(), b.end(), b.expectedAttendees(), b.status(), b.title());
    }

    private static RandomGenerator fixedDraw(double value) {
        return new RandomGenerator() {
            @Override
            public long nextLong() {
                throw new UnsupportedOperationException("only nextDouble() is expected");
            }

            @Override
            public double nextDouble() {
                return value;
            }
        };
    }
}

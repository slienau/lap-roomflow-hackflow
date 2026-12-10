package it.lap.roomflow.simulator.reading;

import it.lap.roomflow.simulator.state.Booking;
import it.lap.roomflow.simulator.state.BookingStatus;
import it.lap.roomflow.simulator.state.Room;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The demo history's past readings (docs/services/simulator.md#stretch-demo-history). No Spring, no broker. */
class HistoryBackfillTests {

    private static final Instant NOW = Instant.parse("2026-12-10T11:40:00Z");
    private static final Instant START = Instant.parse("2026-12-08T09:00:00Z");
    private static final Room ROOM = new Room(UUID.randomUUID(), 30, false);

    private final ReadingRules rules = new ReadingRules(new SimulatorProperties(0.2));

    /** The bookings in these tests were all checked in by the seed. */
    private static final java.util.function.Predicate<UUID> SEEDED = bookingId -> true;

    private HistoryBackfill backfill() {
        return new HistoryBackfill(rules, Duration.ofSeconds(5));
    }

    @Test
    void publishesOneAttendedReadingPerIntervalFromTheStartWhileTheRoomIsInUse() {
        Booking booking = booking("Java Lab Session [history]", BookingStatus.CHECKED_IN, START, Duration.ofHours(1));

        List<SensorReading> readings = backfill().due(List.of(booking), rooms(), SEEDED, NOW);

        // The whole hour (720 readings) or, for a booking that ended early, half to nine tenths of it.
        assertThat(readings).hasSizeBetween(360, 720);
        assertThat(readings.getFirst().timestamp()).isEqualTo(START);
        for (int i = 0; i < readings.size(); i++) {
            assertThat(readings.get(i).timestamp()).isEqualTo(START.plusSeconds(5L * i));
        }
        assertThat(readings).allSatisfy(reading -> {
            assertThat(reading.roomId()).isEqualTo(ROOM.id());
            assertThat(reading.eventType()).isEqualTo(SensorEventType.SENSOR_READING);
            assertThat(reading.peopleCount()).isBetween(14, 20); // 70 to 100 % of 20 expected
        });
    }

    @Test
    void usesSomeSlotsOnlyPartly() {
        List<Integer> sizes = new ArrayList<>();
        // Fixed ids: the share is decided from the booking id, so the outcome is the same in every run.
        for (int i = 0; i < 50; i++) {
            Booking booking = new Booking(new UUID(0x162L, i), ROOM.id(), START, START.plus(Duration.ofHours(1)), 20,
                    BookingStatus.CHECKED_IN, "Study Group [history]");
            sizes.add(backfill().due(List.of(booking), rooms(), SEEDED, NOW).size());
        }

        long full = sizes.stream().filter(size -> size == 720).count();
        assertThat(full).isBetween(15L, 45L); // about 60 % use the whole slot
        assertThat(sizes).allMatch(size -> size >= 360 && size <= 720);
    }

    @Test
    void capsUsedTimeNotReadingsSoAShorterIntervalKeepsTheHistory() {
        assertThat(new HistoryBackfill(rules, Duration.ofSeconds(2)).maxReadings()).isEqualTo(64_800);
        assertThat(new HistoryBackfill(rules, Duration.ofSeconds(10)).maxReadings()).isEqualTo(12_960);
    }

    @Test
    void givesTheSameEventIdsAndCountsAfterARestart() {
        Booking booking = booking("Study Group [history]", BookingStatus.CHECKED_IN, START, Duration.ofMinutes(45));

        List<SensorReading> first = backfill().due(List.of(booking), rooms(), SEEDED, NOW);
        List<SensorReading> afterRestart = backfill().due(List.of(booking), rooms(), SEEDED, NOW);

        assertThat(afterRestart).isEqualTo(first);
        assertThat(first.stream().map(SensorReading::eventId).distinct()).hasSize(first.size());
    }

    @Test
    void publishesEachBookingOnce() {
        HistoryBackfill backfill = backfill();
        Booking booking = booking("Study Group [history]", BookingStatus.CHECKED_IN, START, Duration.ofMinutes(45));

        assertThat(backfill.due(List.of(booking), rooms(), SEEDED, NOW)).isNotEmpty();
        assertThat(backfill.due(List.of(booking), rooms(), SEEDED, NOW)).isEmpty();
    }

    @Test
    void skipsNoShowsLiveBookingsAndBookingsNotOverYet() {
        List<Booking> bookings = List.of(
                booking("Project Meeting [history]", BookingStatus.NO_SHOW, START, Duration.ofHours(1)),
                booking("Project Meeting", BookingStatus.CHECKED_IN, START, Duration.ofHours(1)),
                booking("Project Meeting [history]", BookingStatus.CONFIRMED, START, Duration.ofHours(1)),
                booking("Project Meeting [history]", BookingStatus.CHECKED_IN, NOW.minusSeconds(60),
                        Duration.ofHours(1)));

        assertThat(backfill().due(bookings, rooms(), SEEDED, NOW)).isEmpty();
    }

    @Test
    void skipsALiveBookingTitledLikeTheHistory() {
        Booking live = booking("Retro [history]", BookingStatus.CHECKED_IN, START, Duration.ofHours(1));
        Booking markInside = booking("[history] of computing", BookingStatus.CHECKED_IN, START, Duration.ofHours(1));

        assertThat(backfill().due(List.of(live), rooms(), bookingId -> false, NOW)).isEmpty();
        assertThat(backfill().due(List.of(markInside), rooms(), SEEDED, NOW)).isEmpty();
    }

    @Test
    void waitsForAnUnknownRoom() {
        HistoryBackfill backfill = backfill();
        Booking booking = booking("Study Group [history]", BookingStatus.CHECKED_IN, START, Duration.ofMinutes(45));

        assertThat(backfill.due(List.of(booking), roomId -> Optional.empty(), SEEDED, NOW)).isEmpty();
        assertThat(backfill.due(List.of(booking), rooms(), SEEDED, NOW)).isNotEmpty();
    }

    @Test
    void stopsAtTheCap() {
        List<Booking> bookings = new ArrayList<>();
        // 80 bookings of 1 hour give at least 80 x 360 = 28,800 readings at 5 s and up to 57,600.
        for (int slot = 0; slot < 80; slot++) {
            bookings.add(booking("Lecture [history]", BookingStatus.CHECKED_IN,
                    START.minus(Duration.ofHours(slot)), Duration.ofHours(1)));
        }

        HistoryBackfill backfill = backfill();
        List<SensorReading> readings = backfill.due(bookings, rooms(), SEEDED, NOW);

        assertThat(backfill.maxReadings()).isEqualTo(25_920); // 36 hours at 5 s
        assertThat(readings.size()).isLessThanOrEqualTo(backfill.maxReadings())
                .isGreaterThan(backfill.maxReadings() - 720);
        // A booking over the cap gets none, not a part of its readings, and the next call adds nothing.
        assertThat(readings.stream().map(SensorReading::timestamp).distinct()).hasSize(readings.size());
        assertThat(backfill.due(bookings, rooms(), SEEDED, NOW)).isEmpty();
    }

    private static java.util.function.Function<UUID, Optional<Room>> rooms() {
        Map<UUID, Room> known = Map.of(ROOM.id(), ROOM);
        return roomId -> Optional.ofNullable(known.get(roomId));
    }

    private static Booking booking(String title, BookingStatus status, Instant start, Duration length) {
        return new Booking(UUID.randomUUID(), ROOM.id(), start, start.plus(length), 20, status, title);
    }
}

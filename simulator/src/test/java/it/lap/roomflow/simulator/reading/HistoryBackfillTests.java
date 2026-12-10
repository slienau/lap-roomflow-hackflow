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

    private HistoryBackfill backfill() {
        return new HistoryBackfill(rules, Duration.ofSeconds(5));
    }

    @Test
    void publishesOneAttendedReadingPerIntervalOfACheckedInHistoryBooking() {
        Booking booking = booking("Java Lab Session [history]", BookingStatus.CHECKED_IN, START, Duration.ofHours(1));

        List<SensorReading> readings = backfill().due(List.of(booking), rooms(), NOW);

        assertThat(readings).hasSize(720);
        assertThat(readings.getFirst().timestamp()).isEqualTo(START);
        assertThat(readings.getLast().timestamp()).isEqualTo(START.plus(Duration.ofHours(1)).minusSeconds(5));
        assertThat(readings).allSatisfy(reading -> {
            assertThat(reading.roomId()).isEqualTo(ROOM.id());
            assertThat(reading.eventType()).isEqualTo(SensorEventType.SENSOR_READING);
            assertThat(reading.peopleCount()).isBetween(14, 20); // 70 to 100 % of 20 expected
        });
    }

    @Test
    void givesTheSameEventIdsAndCountsAfterARestart() {
        Booking booking = booking("Study Group [history]", BookingStatus.CHECKED_IN, START, Duration.ofMinutes(45));

        List<SensorReading> first = backfill().due(List.of(booking), rooms(), NOW);
        List<SensorReading> afterRestart = backfill().due(List.of(booking), rooms(), NOW);

        assertThat(afterRestart).isEqualTo(first);
        assertThat(first.stream().map(SensorReading::eventId).distinct()).hasSize(first.size());
    }

    @Test
    void publishesEachBookingOnce() {
        HistoryBackfill backfill = backfill();
        Booking booking = booking("Study Group [history]", BookingStatus.CHECKED_IN, START, Duration.ofMinutes(45));

        assertThat(backfill.due(List.of(booking), rooms(), NOW)).isNotEmpty();
        assertThat(backfill.due(List.of(booking), rooms(), NOW)).isEmpty();
    }

    @Test
    void skipsNoShowsLiveBookingsAndBookingsNotOverYet() {
        List<Booking> bookings = List.of(
                booking("Project Meeting [history]", BookingStatus.NO_SHOW, START, Duration.ofHours(1)),
                booking("Project Meeting", BookingStatus.CHECKED_IN, START, Duration.ofHours(1)),
                booking("Project Meeting [history]", BookingStatus.CONFIRMED, START, Duration.ofHours(1)),
                booking("Project Meeting [history]", BookingStatus.CHECKED_IN, NOW.minusSeconds(60),
                        Duration.ofHours(1)));

        assertThat(backfill().due(bookings, rooms(), NOW)).isEmpty();
    }

    @Test
    void waitsForAnUnknownRoom() {
        HistoryBackfill backfill = backfill();
        Booking booking = booking("Study Group [history]", BookingStatus.CHECKED_IN, START, Duration.ofMinutes(45));

        assertThat(backfill.due(List.of(booking), roomId -> Optional.empty(), NOW)).isEmpty();
        assertThat(backfill.due(List.of(booking), rooms(), NOW)).hasSize(540);
    }

    @Test
    void stopsAtTheCap() {
        List<Booking> bookings = new ArrayList<>();
        // 30 bookings of 1 hour = 21,600 readings at 5 s; the cap allows 27 of them (19,440 readings).
        for (int day = 0; day < 30; day++) {
            bookings.add(booking("Lecture [history]", BookingStatus.CHECKED_IN,
                    START.minus(Duration.ofDays(day)), Duration.ofHours(1)));
        }

        List<SensorReading> readings = backfill().due(bookings, rooms(), NOW);

        assertThat(readings).hasSize(27 * 720);
        assertThat(readings.size()).isLessThanOrEqualTo(HistoryBackfill.MAX_READINGS);
    }

    private static java.util.function.Function<UUID, Optional<Room>> rooms() {
        Map<UUID, Room> known = Map.of(ROOM.id(), ROOM);
        return roomId -> Optional.ofNullable(known.get(roomId));
    }

    private static Booking booking(String title, BookingStatus status, Instant start, Duration length) {
        return new Booking(UUID.randomUUID(), ROOM.id(), start, start.plus(length), 20, status, title);
    }
}

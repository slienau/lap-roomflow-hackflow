package it.lap.roomflow.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The demo history plan keeps booking's rules on its own, since it bypasses the API, and looks like a campus that
 * started using RoomFlow ten days ago. Checked for every day of two weeks, because the plan is relative to today and
 * its weekends move. No Spring, no containers.
 */
class DemoHistoryPlanTests {

    private static final Map<UUID, DemoHistoryPlan.SeedRoom> ROOMS = DemoHistoryPlan.ROOMS.stream()
            .collect(Collectors.toMap(DemoHistoryPlan.SeedRoom::id, Function.identity()));

    static List<Instant> days() {
        return IntStream.range(0, 14)
                .mapToObj(day -> Instant.parse("2026-12-10T11:40:00Z").plus(Duration.ofDays(day))).toList();
    }

    @ParameterizedTest
    @MethodSource("days")
    void liesInTheTenDaysBeforeTodayAndWasMadeBeforeEachStart(Instant now) {
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        Instant launch = today.minusDays(DemoHistoryPlan.DAYS).atStartOfDay().toInstant(ZoneOffset.UTC);
        assertThat(DemoHistoryPlan.plan(now)).allSatisfy(entry -> {
            assertThat(entry.createdAt()).isAfterOrEqualTo(launch);
            assertThat(entry.createdAt()).isBeforeOrEqualTo(entry.start().minus(Duration.ofHours(2)));
            assertThat(entry.start()).isBefore(entry.end());
            assertThat(entry.end()).isBefore(today.atStartOfDay().toInstant(ZoneOffset.UTC));
            assertThat(Duration.between(entry.start(), entry.end())).isBetween(Duration.ofMinutes(30),
                    Duration.ofHours(3));
            assertThat(Duration.between(entry.createdAt(), entry.start())).isLessThan(Duration.ofDays(6));
        });
    }

    @ParameterizedTest
    @MethodSource("days")
    void neverOverlapsInARoomAndStaysWithinCapacity(Instant now) {
        List<DemoHistoryPlan.Entry> plan = DemoHistoryPlan.plan(now);
        assertThat(plan).allSatisfy(entry -> {
            DemoHistoryPlan.SeedRoom room = ROOMS.get(entry.roomId());
            assertThat(room).as("seed room").isNotNull();
            assertThat(entry.expectedAttendees()).isBetween(1, room.capacity());
            assertThat(entry.title()).endsWith(" " + DemoHistoryPlan.MARK);
        });
        for (DemoHistoryPlan.Entry a : plan) {
            for (DemoHistoryPlan.Entry b : plan) {
                if (a != b && a.roomId().equals(b.roomId())) {
                    boolean overlap = a.start().isBefore(b.end()) && b.start().isBefore(a.end());
                    assertThat(overlap).as("%s overlaps %s", a, b).isFalse();
                }
            }
        }
    }

    @ParameterizedTest
    @MethodSource("days")
    void picksUpAfterTheLaunchWithUnevenWeekdaysAndQuietWeekends(Instant now) {
        List<DemoHistoryPlan.Entry> plan = DemoHistoryPlan.plan(now);
        Map<LocalDate, Long> madePerDay = plan.stream().collect(Collectors.groupingBy(
                entry -> LocalDate.ofInstant(entry.createdAt(), ZoneOffset.UTC), TreeMap::new, Collectors.counting()));

        assertThat(plan).hasSizeBetween(20, 50);
        madePerDay.forEach((day, count) -> {
            boolean weekend = day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY;
            assertThat(count).as("bookings made on %s", day).isBetween(1L, weekend ? 1L : 10L);
        });
        List<Long> weekdayCounts = madePerDay.entrySet().stream()
                .filter(day -> day.getKey().getDayOfWeek().getValue() <= 5).map(Map.Entry::getValue).toList();
        assertThat(weekdayCounts.stream().distinct().count()).as("weekday counts %s", weekdayCounts)
                .isGreaterThanOrEqualTo(4);
        assertThat(weekdayCounts.getFirst()).as("launch day").isLessThan(weekdayCounts.stream()
                .mapToLong(Long::longValue).max().orElseThrow());
    }

    @ParameterizedTest
    @MethodSource("days")
    void hasAPlausibleNoShowRateAndARealRanking(Instant now) {
        Instant weekAgo = now.minus(Duration.ofDays(7));
        List<DemoHistoryPlan.Entry> lastWeek = DemoHistoryPlan.plan(now).stream()
                .filter(entry -> entry.start().isAfter(weekAgo)).toList();
        long noShows = lastWeek.stream().filter(entry -> !entry.attended()).count();
        assertThat((double) noShows / lastWeek.size()).isBetween(0.08, 0.35);

        Map<UUID, Long> perRoom = lastWeek.stream()
                .collect(Collectors.groupingBy(DemoHistoryPlan.Entry::roomId, Collectors.counting()));
        assertThat(perRoom.values().stream().distinct().count()).as("booking counts per room")
                .isGreaterThanOrEqualTo(4);
    }

    @ParameterizedTest
    @MethodSource("days")
    void staysUnderTheSimulatorsCap(Instant now) {
        // The simulator backfills at most one reading per SIMULATOR_INTERVAL (5 s by default) of each attended
        // booking and stops at 26,000 (HistoryBackfill.MAX_READINGS). Even if every attended booking used its whole
        // slot, the cap must not cut off any of them.
        long attendedSeconds = DemoHistoryPlan.plan(now).stream().filter(DemoHistoryPlan.Entry::attended)
                .mapToLong(entry -> Duration.between(entry.start(), entry.end()).toSeconds()).sum();
        assertThat(attendedSeconds / 5).isLessThanOrEqualTo(26_000);
    }

    @ParameterizedTest
    @MethodSource("days")
    void isTheSameForTheSameDay(Instant now) {
        assertThat(DemoHistoryPlan.plan(now.plus(Duration.ofHours(5)))).isEqualTo(DemoHistoryPlan.plan(now));
    }
}

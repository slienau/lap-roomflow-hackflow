package it.lap.roomflow.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** The demo history plan keeps booking's rules on its own, since it bypasses the API. No Spring, no containers. */
class DemoHistoryPlanTests {

    private static final Instant NOW = Instant.parse("2026-12-10T11:40:00Z");
    private static final Map<java.util.UUID, DemoHistoryPlan.SeedRoom> ROOMS = DemoHistoryPlan.ROOMS.stream()
            .collect(Collectors.toMap(DemoHistoryPlan.SeedRoom::id, Function.identity()));

    private final List<DemoHistoryPlan.Entry> plan = DemoHistoryPlan.plan(NOW);

    @Test
    void coversTheLastTenDaysButNotToday() {
        LocalDate today = LocalDate.ofInstant(NOW, ZoneOffset.UTC);
        assertThat(plan).allSatisfy(entry -> {
            LocalDate day = LocalDate.ofInstant(entry.start(), ZoneOffset.UTC);
            assertThat(day).isBetween(today.minusDays(DemoHistoryPlan.DAYS), today.minusDays(1));
            assertThat(entry.end()).isBefore(today.atStartOfDay().toInstant(ZoneOffset.UTC));
        });
        long days = plan.stream().map(entry -> LocalDate.ofInstant(entry.start(), ZoneOffset.UTC)).distinct().count();
        assertThat(days).isGreaterThanOrEqualTo(7);
    }

    @Test
    void bookingsWereMadeAfterTheLaunchAndBeforeTheyStart() {
        Instant launch = LocalDate.ofInstant(NOW, ZoneOffset.UTC).minusDays(DemoHistoryPlan.DAYS).atTime(7, 0)
                .toInstant(ZoneOffset.UTC);
        assertThat(plan).allSatisfy(entry -> {
            assertThat(entry.createdAt()).isAfterOrEqualTo(launch);
            assertThat(entry.createdAt()).isBeforeOrEqualTo(entry.start().minus(Duration.ofHours(2)));
            assertThat(entry.start()).isBefore(entry.end());
        });
    }

    @Test
    void neverOverlapsInARoomAndStaysWithinCapacity() {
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

    @Test
    void hasAPlausibleNoShowShareAndFewEnoughReadings() {
        long noShows = plan.stream().filter(entry -> !entry.attended()).count();
        assertThat(plan).hasSizeBetween(15, 45);
        assertThat((double) noShows / plan.size()).isBetween(0.1, 0.35);
        // The simulator backfills one reading per SIMULATOR_INTERVAL (5 s by default) of every attended booking.
        long attendedSeconds = plan.stream().filter(DemoHistoryPlan.Entry::attended)
                .mapToLong(entry -> Duration.between(entry.start(), entry.end()).toSeconds()).sum();
        assertThat(attendedSeconds / 5).isLessThanOrEqualTo(20_000);
    }

    @Test
    void isTheSameForTheSameDay() {
        assertThat(DemoHistoryPlan.plan(NOW.plus(Duration.ofHours(5)))).isEqualTo(plan);
    }
}

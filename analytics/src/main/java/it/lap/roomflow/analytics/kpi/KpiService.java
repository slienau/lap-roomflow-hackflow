package it.lap.roomflow.analytics.kpi;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Computes dashboard KPI tile figures from the analytics read model.
 */
@Service
class KpiService {

    private static final int STALE_INTERVAL_MULTIPLIER = 3;
    private static final int NO_SHOW_WINDOW_DAYS = 7;

    private final KpiQueryRepository repository;
    private final Clock clock;
    private final ZoneId campusTimezone;
    private final Duration simulatorInterval;

    KpiService(
            KpiQueryRepository repository,
            Clock clock,
            @Value("${roomflow.analytics.campus-timezone}") ZoneId campusTimezone,
            @Value("${roomflow.analytics.simulator-interval}") Duration simulatorInterval) {
        this.repository = repository;
        this.clock = clock;
        this.campusTimezone = campusTimezone;
        this.simulatorInterval = simulatorInterval;
    }

    @Transactional(readOnly = true)
    KpisResponse getKpis(@Nullable UUID buildingId) {
        Instant now = clock.instant();
        LocalDate today = ZonedDateTime.ofInstant(now, campusTimezone).toLocalDate();
        Instant todayStart = today.atStartOfDay(campusTimezone).toInstant();
        Instant tomorrowStart = today.plusDays(1).atStartOfDay(campusTimezone).toInstant();
        Instant freshCutoff = now.minus(simulatorInterval.multipliedBy(STALE_INTERVAL_MULTIPLIER));
        Instant windowStart = now.minus(Duration.ofDays(NO_SHOW_WINDOW_DAYS));

        long rooms = repository.countActiveRooms(buildingId);
        long bookingsToday = repository.countBookingsToday(todayStart, tomorrowStart, buildingId);
        long roomsOccupiedNow = repository.countRoomsOccupiedNow(freshCutoff, buildingId);
        KpiQueryRepository.NoShowCounts noShowCounts =
                repository.countResolvedBookingsInWindow(windowStart, now, buildingId);

        Double noShowRate7d = noShowCounts.totalResolved() == 0
                ? null
                : (double) noShowCounts.noShowCount() / noShowCounts.totalResolved();

        return new KpisResponse(rooms, bookingsToday, roomsOccupiedNow, noShowRate7d);
    }
}

package it.lap.roomflow.analytics.charts;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Computes chart series and top-room rankings from the analytics read model.
 */
@Service
class ChartsService {

    private static final int MAX_DAYS = 365;
    private static final int MAX_LIMIT = 100;
    private static final double SECONDS_PER_HOUR = 3600.0;

    private final ChartsQueryRepository repository;
    private final Clock clock;
    private final ZoneId campusTimezone;

    ChartsService(
            ChartsQueryRepository repository,
            Clock clock,
            @Value("${roomflow.analytics.campus-timezone}") ZoneId campusTimezone) {
        this.repository = repository;
        this.clock = clock;
        this.campusTimezone = campusTimezone;
    }

    @Transactional(readOnly = true)
    List<BookingsPerDayResponse> getBookingsPerDay(int days, @Nullable UUID buildingId) {
        validateDays(days);

        LocalDate today = ZonedDateTime.ofInstant(clock.instant(), campusTimezone).toLocalDate();
        LocalDate firstDay = today.minusDays(days - 1L);
        Instant windowStart = firstDay.atStartOfDay(campusTimezone).toInstant();
        Instant windowEnd = today.plusDays(1).atStartOfDay(campusTimezone).toInstant();

        Map<LocalDate, Long> countsByDay = repository.countBookingsCreatedPerDay(
                windowStart, windowEnd, campusTimezone, buildingId);

        List<BookingsPerDayResponse> series = new ArrayList<>(days);
        for (int offset = 0; offset < days; offset++) {
            LocalDate day = firstDay.plusDays(offset);
            series.add(new BookingsPerDayResponse(day, countsByDay.getOrDefault(day, 0L)));
        }
        return series;
    }

    @Transactional(readOnly = true)
    List<BookedVsUsedResponse> getBookedVsUsed(int days, @Nullable UUID buildingId) {
        validateDays(days);

        Instant now = clock.instant();
        Instant windowStart = now.minus(Duration.ofDays(days));
        return repository.findBookedVsUsed(windowStart, now, buildingId);
    }

    @Transactional(readOnly = true)
    List<TopRoomResponse> getTopRooms(int days, int limit, @Nullable UUID buildingId) {
        validateDays(days);
        validateLimit(limit);

        Instant now = clock.instant();
        Instant windowStart = now.minus(Duration.ofDays(days));
        return repository.findTopRooms(windowStart, now, limit, buildingId).stream()
                .map(row -> {
                    double bookedHours = row.bookedSeconds() / SECONDS_PER_HOUR;
                    Double utilisation = row.bookedSeconds() <= 0.0
                            ? null
                            : Math.min(1.0, row.occupiedInBookingSeconds() / row.bookedSeconds());
                    return new TopRoomResponse(
                            row.roomId(),
                            row.roomName(),
                            row.bookingCount(),
                            bookedHours,
                            utilisation);
                })
                .toList();
    }

    private static void validateDays(int days) {
        if (days < 1 || days > MAX_DAYS) {
            throw new IllegalArgumentException("days must be between 1 and " + MAX_DAYS);
        }
    }

    private static void validateLimit(int limit) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT);
        }
    }
}

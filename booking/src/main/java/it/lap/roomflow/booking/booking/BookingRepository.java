package it.lap.roomflow.booking.booking;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface BookingRepository extends JpaRepository<Booking, UUID>, JpaSpecificationExecutor<Booking> {

    /**
     * The active bookings ({@code CONFIRMED} or {@code CHECKED_IN}) of a room that overlap {@code [start, end)},
     * ordered by start. Intervals are half-open, so a booking ending at {@code start} or starting at {@code end} does
     * not overlap (GLOSSARY.md: overlap). Served by {@code booking_room_interval_idx}.
     */
    @Query("""
            SELECT b FROM Booking b
             WHERE b.roomId = :roomId AND b.startAt < :end AND b.endAt > :start
               AND b.status IN (it.lap.roomflow.booking.booking.BookingStatus.CONFIRMED,
                                it.lap.roomflow.booking.booking.BookingStatus.CHECKED_IN)
             ORDER BY b.startAt, b.id
            """)
    List<Booking> findActiveOverlapping(@Param("roomId") UUID roomId, @Param("start") Instant start,
            @Param("end") Instant end);

    /**
     * Ids of the {@code CONFIRMED} bookings of a room that end after {@code cutoff}, ordered by start: the bookings a
     * room deletion cancels (docs/services/booking.md#events). Reads without locking; each cancellation locks its row
     * with the conditional {@link #cancelConfirmed}.
     */
    @Query("""
            SELECT b.id FROM Booking b
             WHERE b.roomId = :roomId AND b.endAt > :cutoff
               AND b.status = it.lap.roomflow.booking.booking.BookingStatus.CONFIRMED
             ORDER BY b.startAt, b.id
            """)
    List<UUID> findConfirmedEndingAfter(@Param("roomId") UUID roomId, @Param("cutoff") Instant cutoff);

    /**
     * Changes the writable fields of a {@code CONFIRMED} booking. Returns 0 if the booking is no longer
     * {@code CONFIRMED}, e.g. because a reading checked it in meanwhile; the caller then rejects the change.
     *
     * <p>{@code updatedAt} never moves backwards: it is the event timestamp, analytics drops an event older than the
     * one it stored, and {@code now} is read before the row is locked, so a change that overtook another could
     * otherwise carry the older timestamp (docs/services/booking.md#events).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE Booking b
               SET b.organizer = :organizer, b.title = :title, b.startAt = :startAt, b.endAt = :endAt,
                   b.expectedAttendees = :expectedAttendees, b.updatedAt = greatest(:now, b.updatedAt)
             WHERE b.id = :id AND b.status = it.lap.roomflow.booking.booking.BookingStatus.CONFIRMED
            """)
    int updateConfirmed(@Param("id") UUID id, @Param("organizer") String organizer, @Param("title") String title,
            @Param("startAt") Instant startAt, @Param("endAt") Instant endAt,
            @Param("expectedAttendees") int expectedAttendees, @Param("now") Instant now);

    /**
     * Cancels a {@code CONFIRMED} booking. Returns 1 only for the one writer that made the transition, so only
     * that writer publishes {@code BOOKING_CANCELLED} (docs/services/booking.md: one transition per booking).
     * {@code updatedAt} never moves backwards, see {@link #updateConfirmed}.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE Booking b
               SET b.status = it.lap.roomflow.booking.booking.BookingStatus.CANCELLED,
                   b.updatedAt = greatest(:now, b.updatedAt)
             WHERE b.id = :id AND b.status = it.lap.roomflow.booking.booking.BookingStatus.CONFIRMED
            """)
    int cancelConfirmed(@Param("id") UUID id, @Param("now") Instant now);

    /**
     * The {@code CONFIRMED} bookings of a room whose check-in window {@code [start, min(start + window, end))}
     * contains {@code readingAt}. {@code windowOpenedAfter} is {@code readingAt - window}: {@code readingAt < start +
     * window} is the same as {@code start > readingAt - window}.
     */
    @Query("""
            SELECT b.id FROM Booking b
             WHERE b.roomId = :roomId AND b.status = it.lap.roomflow.booking.booking.BookingStatus.CONFIRMED
               AND b.startAt <= :readingAt AND b.startAt > :windowOpenedAfter AND b.endAt > :readingAt
             ORDER BY b.startAt, b.id
            """)
    List<UUID> findCheckInCandidates(@Param("roomId") UUID roomId, @Param("readingAt") Instant readingAt,
            @Param("windowOpenedAfter") Instant windowOpenedAfter);

    /**
     * Checks in a {@code CONFIRMED} booking if {@code readingAt} still lies in its window. Returns 1 only for the one
     * writer that made the transition. The window is checked again here because a concurrent {@code PUT} may have
     * moved the booking since {@link #findCheckInCandidates}; PostgreSQL re-evaluates the condition on the latest
     * row version. {@code updatedAt} never moves backwards, see {@link #updateConfirmed}.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE Booking b
               SET b.status = it.lap.roomflow.booking.booking.BookingStatus.CHECKED_IN,
                   b.updatedAt = greatest(:now, b.updatedAt)
             WHERE b.id = :id AND b.status = it.lap.roomflow.booking.booking.BookingStatus.CONFIRMED
               AND b.startAt <= :readingAt AND b.startAt > :windowOpenedAfter AND b.endAt > :readingAt
            """)
    int checkInConfirmed(@Param("id") UUID id, @Param("readingAt") Instant readingAt,
            @Param("windowOpenedAfter") Instant windowOpenedAfter, @Param("now") Instant now);
}

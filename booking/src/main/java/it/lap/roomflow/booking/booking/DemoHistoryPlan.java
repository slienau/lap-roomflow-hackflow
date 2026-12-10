package it.lap.roomflow.booking.booking;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/**
 * The bookings of the demo history (docs/services/booking.md#demo-history): what a campus that started using RoomFlow
 * {@link #DAYS} days ago would have booked. Pure and deterministic: the same day gives the same plan.
 *
 * <p>Every booking lies in one of the {@link #DAYS} days before today (UTC), so today stays free for live data. A
 * room gets at most one booking per day, so no two bookings overlap, and attendees stay within the room's capacity.
 * Each booking was made during the day before it starts, at the latest two hours before, and never before the launch
 * (07:00 UTC on the first day).
 */
final class DemoHistoryPlan {

    static final int DAYS = 10;
    static final String MARK = "[history]";

    /** Catalog's seed rooms (catalog/src/main/resources/db/migration/V4__seed_buildings_and_rooms.sql). */
    static final List<SeedRoom> ROOMS = List.of(
            new SeedRoom(uuid("101"), 120, Kind.LECTURE),
            new SeedRoom(uuid("102"), 80, Kind.LECTURE),
            new SeedRoom(uuid("103"), 30, Kind.LAB),
            new SeedRoom(uuid("104"), 24, Kind.LAB),
            new SeedRoom(uuid("105"), 20, Kind.LAB),
            new SeedRoom(uuid("106"), 25, Kind.LAB),
            new SeedRoom(uuid("107"), 4, Kind.MEETING),
            new SeedRoom(uuid("108"), 6, Kind.MEETING),
            new SeedRoom(uuid("109"), 12, Kind.MEETING),
            new SeedRoom(uuid("110"), 8, Kind.MEETING),
            new SeedRoom(uuid("111"), 10, Kind.MEETING),
            new SeedRoom(uuid("112"), 4, Kind.MEETING));

    /** A booking is made at most this long before its start, and at least {@link #LEAD_TIME} before. */
    private static final Duration BOOKED_WITHIN = Duration.ofDays(1); // config-check: ok shape of the demo data
    private static final Duration LEAD_TIME = Duration.ofHours(2); // config-check: ok shape of the demo data
    private static final long RANDOM_SEED = 162;
    private static final double NO_SHOW_SHARE = 0.2;
    private static final int[] START_HOURS_UTC = {7, 8, 9, 10, 12, 13, 14, 15};
    private static final int[] LENGTHS_MINUTES = {45, 60, 60, 90};
    private static final List<String> ORGANIZERS = List.of(
            "ada.lovelace@campus.example", "alan.turing@campus.example", "grace.hopper@campus.example",
            "edsger.dijkstra@campus.example", "barbara.liskov@campus.example");

    private DemoHistoryPlan() {
    }

    enum Kind {
        LECTURE(List.of("Distributed Systems Lecture", "Algorithms Lecture", "Databases Lecture")),
        LAB(List.of("Java Lab Session", "Electronics Practicum", "Robotics Workshop")),
        MEETING(List.of("Project Meeting", "Thesis Supervision", "Study Group", "Office Hours"));

        final List<String> titles;

        Kind(List<String> titles) {
            this.titles = titles;
        }
    }

    record SeedRoom(UUID id, int capacity, Kind kind) {
    }

    /** One booking of the history; {@code attended} decides CHECKED_IN or NO_SHOW. */
    record Entry(UUID roomId, String organizer, String title, Instant start, Instant end, int expectedAttendees,
                 Instant createdAt, boolean attended) {
    }

    /** The history for the {@link #DAYS} days before {@code now}'s day (UTC), ordered by creation time. */
    static List<Entry> plan(Instant now) {
        Random random = new Random(RANDOM_SEED);
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        Instant launch = today.minusDays(DAYS).atTime(7, 0).toInstant(ZoneOffset.UTC);
        List<Entry> entries = new ArrayList<>();
        for (int daysAgo = DAYS; daysAgo >= 1; daysAgo--) {
            LocalDate day = today.minusDays(daysAgo);
            boolean weekend = day.getDayOfWeek().getValue() >= 6;
            int count = weekend ? random.nextInt(0, 2) : random.nextInt(2, 5);
            List<SeedRoom> rooms = new ArrayList<>(ROOMS);
            Collections.shuffle(rooms, random);
            for (SeedRoom room : rooms.subList(0, count)) {
                Instant start = day.atTime(START_HOURS_UTC[random.nextInt(START_HOURS_UTC.length)], 0)
                        .toInstant(ZoneOffset.UTC);
                Instant end = start.plus(Duration.ofMinutes(LENGTHS_MINUTES[random.nextInt(LENGTHS_MINUTES.length)]));
                Instant latestCreation = start.minus(LEAD_TIME);
                Instant earliestCreation = later(launch, start.minus(BOOKED_WITHIN));
                long spanSeconds = Duration.between(earliestCreation, latestCreation).toSeconds();
                Instant createdAt = earliestCreation.plusSeconds(spanSeconds <= 0 ? 0 : random.nextLong(spanSeconds))
                        .truncatedTo(ChronoUnit.MINUTES);
                int attendees = (int) Math.max(2, Math.round(room.capacity() * random.nextDouble(0.5, 0.9)));
                String title = room.kind().titles.get(random.nextInt(room.kind().titles.size())) + " " + MARK;
                String organizer = ORGANIZERS.get(random.nextInt(ORGANIZERS.size()));
                boolean attended = random.nextDouble() >= NO_SHOW_SHARE;
                entries.add(new Entry(room.id(), organizer, title, start, end,
                        Math.min(attendees, room.capacity()), createdAt, attended));
            }
        }
        entries.sort((a, b) -> a.createdAt().compareTo(b.createdAt()));
        return List.copyOf(entries);
    }

    private static Instant later(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }

    private static UUID uuid(String room) {
        return UUID.fromString("00000000-0000-4000-a000-000000000" + room);
    }
}

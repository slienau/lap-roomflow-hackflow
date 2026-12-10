package it.lap.roomflow.booking.booking;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/**
 * The bookings of the demo history (docs/services/booking.md#demo-history): what a campus that started using RoomFlow
 * {@link #DAYS} days ago would have booked. Pure and deterministic: the same day gives the same plan.
 *
 * <p>Bookings are planned by the day they were made. Weekdays pick up from a slow launch day to about five to eight
 * bookings, with ups and downs; weekends get none or one. Each booking starts a few hours to five days after it was
 * made (two or three days ahead, moved to Monday when that is a weekend), always before today (UTC), so today stays
 * free for live data. Rooms are picked with uneven weights, lengths
 * and fill levels depend on the kind of room, and no two bookings of a room overlap. About one in five is a no-show,
 * more on some days than on others.
 */
final class DemoHistoryPlan {

    static final int DAYS = 10;
    static final String MARK = "[history]";

    /** Catalog's seed rooms (catalog/src/main/resources/db/migration/V4__seed_buildings_and_rooms.sql). */
    static final List<SeedRoom> ROOMS = List.of(
            new SeedRoom(uuid("101"), 120, Kind.LECTURE, 5),
            new SeedRoom(uuid("102"), 80, Kind.LECTURE, 4),
            new SeedRoom(uuid("103"), 30, Kind.LAB, 6),
            new SeedRoom(uuid("104"), 24, Kind.LAB, 2),
            new SeedRoom(uuid("105"), 20, Kind.LAB, 1),
            new SeedRoom(uuid("106"), 25, Kind.LAB, 3),
            new SeedRoom(uuid("107"), 4, Kind.MEETING, 3),
            new SeedRoom(uuid("108"), 6, Kind.MEETING, 7),
            new SeedRoom(uuid("109"), 12, Kind.MEETING, 5),
            new SeedRoom(uuid("110"), 8, Kind.MEETING, 2),
            new SeedRoom(uuid("111"), 10, Kind.MEETING, 6),
            new SeedRoom(uuid("112"), 4, Kind.MEETING, 1));

    /** A booking made for the same day starts at least this long after it was made. */
    private static final Duration LEAD_TIME = Duration.ofHours(2); // config-check: ok shape of the demo data
    /** Weekday bookings made per day, from the launch day on; the last entry repeats. */
    private static final int[] WEEKDAY_GROWTH = {2, 3, 5, 4, 6, 5, 7, 6};
    private static final long RANDOM_SEED = 162;
    private static final int FIRST_HOUR_UTC = 7;
    private static final int LAST_START_HOUR_UTC = 16;
    private static final List<String> ORGANIZERS = List.of(
            "ada.lovelace@campus.example", "alan.turing@campus.example", "grace.hopper@campus.example",
            "edsger.dijkstra@campus.example", "barbara.liskov@campus.example", "donald.knuth@campus.example",
            "margaret.hamilton@campus.example");

    private DemoHistoryPlan() {
    }

    enum Kind {
        LECTURE(List.of("Distributed Systems Lecture", "Algorithms Lecture", "Databases Lecture",
                "Software Engineering Lecture"), new int[] {60, 60, 90, 120}, 0.45),
        LAB(List.of("Java Lab Session", "Electronics Practicum", "Robotics Workshop", "Chemistry Practicum"),
                new int[] {45, 60, 60, 90}, 0.5),
        MEETING(List.of("Project Meeting", "Thesis Supervision", "Study Group", "Office Hours", "Team Sync"),
                new int[] {30, 30, 45, 45, 60, 90}, 0.4);

        final List<String> titles;
        final int[] lengthsMinutes;
        /** The lowest share of the capacity a booking of this kind expects. */
        final double minFill;

        Kind(List<String> titles, int[] lengthsMinutes, double minFill) {
            this.titles = titles;
            this.lengthsMinutes = lengthsMinutes;
            this.minFill = minFill;
        }
    }

    /** {@code weight}: how often the room is picked relative to the others. */
    record SeedRoom(UUID id, int capacity, Kind kind, int weight) {
    }

    /** One booking of the history; {@code attended} decides CHECKED_IN or NO_SHOW. */
    record Entry(UUID roomId, String organizer, String title, Instant start, Instant end, int expectedAttendees,
                 Instant createdAt, boolean attended) {
    }

    /** The history for the {@link #DAYS} days before {@code now}'s day (UTC), ordered by creation time. */
    static List<Entry> plan(Instant now) {
        Random random = new Random(RANDOM_SEED);
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        Instant endOfHistory = today.atStartOfDay().toInstant(ZoneOffset.UTC);
        List<Entry> entries = new ArrayList<>();
        int weekdaysSinceLaunch = 0;
        int previousCount = -1;
        for (int daysAgo = DAYS; daysAgo >= 1; daysAgo--) {
            LocalDate day = today.minusDays(daysAgo);
            int count;
            if (isWeekend(day)) {
                count = random.nextInt(0, 2);
            } else {
                int base = WEEKDAY_GROWTH[Math.min(weekdaysSinceLaunch, WEEKDAY_GROWTH.length - 1)];
                count = Math.max(1, base + random.nextInt(-2, 3));
                if (count == previousCount) {
                    count = Math.max(1, count + (random.nextBoolean() ? 1 : -1));
                }
                weekdaysSinceLaunch++;
            }
            previousCount = count;
            double noShowShare = random.nextDouble(0.06, 0.26);
            for (int i = 0; i < count; i++) {
                Entry entry = book(day, endOfHistory, noShowShare, entries, random);
                if (entry != null) {
                    entries.add(entry);
                }
            }
        }
        entries.sort(Comparator.comparing(Entry::createdAt).thenComparing(Entry::start));
        return List.copyOf(entries);
    }

    /** One booking made on {@code day}, or null if no free slot was found in a few tries. */
    private static Entry book(LocalDate day, Instant endOfHistory, double noShowShare, List<Entry> planned,
                              Random random) {
        Instant createdAt = day.atTime(FIRST_HOUR_UTC, 0).toInstant(ZoneOffset.UTC)
                .plus(random.nextInt(0, 6 * 60), ChronoUnit.MINUTES);
        for (int attempt = 0; attempt < 10; attempt++) {
            SeedRoom room = pickRoom(random);
            int lengthMinutes = room.kind().lengthsMinutes[random.nextInt(room.kind().lengthsMinutes.length)];
            // Made for the same day, the next day, or two to three days ahead; never for a weekend in advance.
            double lead = random.nextDouble();
            int daysAhead = lead < 0.35 ? 0 : lead < 0.7 ? 1 : random.nextInt(2, 4);
            LocalDate startDay = daysAhead == 0 ? day : nextWeekday(day.plusDays(daysAhead));
            Instant dayStart = startDay.atStartOfDay().toInstant(ZoneOffset.UTC);
            Instant earliest = daysAhead == 0
                    ? createdAt.plus(LEAD_TIME)
                    : dayStart.plus(FIRST_HOUR_UTC, ChronoUnit.HOURS);
            long firstSlot = (Duration.between(dayStart, earliest).toMinutes() + 29) / 30;
            long lastSlot = LAST_START_HOUR_UTC * 2L;
            if (firstSlot > lastSlot) {
                continue;
            }
            Instant start = dayStart.plus(random.nextLong(firstSlot, lastSlot + 1) * 30, ChronoUnit.MINUTES);
            Instant end = start.plus(lengthMinutes, ChronoUnit.MINUTES);
            if (!end.isBefore(endOfHistory) || overlaps(planned, room.id(), start, end)) {
                continue;
            }
            double fill = random.nextDouble(room.kind().minFill, 1.0);
            int attendees = (int) Math.min(room.capacity(), Math.max(2, Math.round(room.capacity() * fill)));
            String title = room.kind().titles.get(random.nextInt(room.kind().titles.size())) + " " + MARK;
            String organizer = ORGANIZERS.get(random.nextInt(ORGANIZERS.size()));
            boolean attended = random.nextDouble() >= noShowShare;
            return new Entry(room.id(), organizer, title, start, end, attendees, createdAt, attended);
        }
        return null;
    }

    private static SeedRoom pickRoom(Random random) {
        int pick = random.nextInt(ROOMS.stream().mapToInt(SeedRoom::weight).sum());
        for (SeedRoom room : ROOMS) {
            pick -= room.weight();
            if (pick < 0) {
                return room;
            }
        }
        throw new IllegalStateException("Room weights changed while picking");
    }

    private static boolean overlaps(List<Entry> planned, UUID roomId, Instant start, Instant end) {
        return planned.stream().anyMatch(entry -> entry.roomId().equals(roomId)
                && entry.start().isBefore(end) && start.isBefore(entry.end()));
    }

    private static boolean isWeekend(LocalDate day) {
        return day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY;
    }

    private static LocalDate nextWeekday(LocalDate day) {
        LocalDate next = day;
        while (isWeekend(next)) {
            next = next.plusDays(1);
        }
        return next;
    }

    private static UUID uuid(String room) {
        return UUID.fromString("00000000-0000-4000-a000-000000000" + room);
    }
}

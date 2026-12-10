-- Marker of the demo-history seed (docs/services/booking.md#demo-history): one row once DemoHistorySeeder has run,
-- so it runs at most once per database, also after restarts and a `docker compose down` without -v.
-- bookings = how many [history] bookings it inserted (0 if it found bookings already and skipped).
CREATE TABLE demo_history (
    id        boolean     PRIMARY KEY DEFAULT true CHECK (id),
    seeded_at timestamptz NOT NULL,
    bookings  integer     NOT NULL
);

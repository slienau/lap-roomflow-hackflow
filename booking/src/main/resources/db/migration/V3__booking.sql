-- Bookings, owned by this service (docs/services/booking.md#data-model). Rows are never deleted:
-- DELETE /bookings/{id} sets status CANCELLED (ADR 0008).
-- No foreign key to room_replica: rooms arrive through catalog.rooms (docs/events.md, consumer rule 6).
CREATE TABLE booking (
    id                 uuid         PRIMARY KEY,
    room_id            uuid         NOT NULL,
    organizer          text         NOT NULL,
    title              varchar(200) NOT NULL,
    start_at           timestamptz  NOT NULL,
    end_at             timestamptz  NOT NULL,
    expected_attendees integer      NOT NULL CHECK (expected_attendees >= 1),
    status             varchar(20)  NOT NULL CHECK (status IN ('CONFIRMED', 'CHECKED_IN', 'CANCELLED', 'NO_SHOW')),
    created_at         timestamptz  NOT NULL,
    updated_at         timestamptz  NOT NULL,
    CHECK (start_at < end_at)
);

-- Serves the per-room overlap queries (GET /bookings?roomId=&from=&to=, and the overlap rule).
CREATE INDEX booking_room_interval_idx ON booking (room_id, start_at, end_at);

-- Room replica, written only by the catalog.rooms consumer (docs/services/booking.md#data-model).
-- Rows are never deleted: ROOM_DELETED sets deleted = true, so bookings keep a valid room reference.
CREATE TABLE room_replica (
    id          uuid         PRIMARY KEY,
    building_id uuid         NOT NULL,
    name        varchar(255) NOT NULL,
    capacity    integer      NOT NULL CHECK (capacity >= 1),
    type        varchar(20)  NOT NULL,
    deleted     boolean      NOT NULL,
    -- Timestamp of the event that wrote the row (the change in Catalog), not the processing time.
    updated_at  timestamptz  NOT NULL
);

-- Consumer idempotency: one row per processed eventId, inserted in the same transaction
-- as the change it caused (docs/events.md#consumer-rules, rule 1).
CREATE TABLE processed_event (
    event_id     uuid        PRIMARY KEY,
    processed_at timestamptz NOT NULL
);

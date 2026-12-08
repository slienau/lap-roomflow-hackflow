-- Read model built exclusively from Kafka events (docs/services/analytics.md).
-- No foreign keys between tables populated from different topics (docs/events.md, consumer rule 6).

CREATE TABLE processed_event (
    event_id     UUID        PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE room (
    id          UUID        PRIMARY KEY,
    building_id UUID        NOT NULL,
    name        TEXT        NOT NULL,
    capacity    INTEGER     NOT NULL,
    deleted     BOOLEAN     NOT NULL DEFAULT FALSE,
    updated_at  TIMESTAMPTZ NOT NULL
);

CREATE TABLE booking (
    id          UUID        PRIMARY KEY,
    room_id     UUID        NOT NULL,
    start_at    TIMESTAMPTZ NOT NULL,
    end_at      TIMESTAMPTZ NOT NULL,
    status      TEXT        NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL,
    updated_at  TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_booking_room_id ON booking (room_id);
CREATE INDEX idx_booking_start_at ON booking (start_at);
CREATE INDEX idx_booking_created_at ON booking (created_at);

CREATE TABLE room_current_occupancy (
    room_id      UUID        PRIMARY KEY,
    people_count INTEGER     NOT NULL,
    measured_at  TIMESTAMPTZ NOT NULL
);

CREATE TABLE occupancy_reading (
    event_id         UUID        PRIMARY KEY,
    room_id          UUID        NOT NULL,
    measured_at      TIMESTAMPTZ NOT NULL,
    occupied_seconds INTEGER     NOT NULL
);

CREATE INDEX idx_occupancy_reading_room_measured ON occupancy_reading (room_id, measured_at);
CREATE INDEX idx_occupancy_reading_measured ON occupancy_reading (measured_at);

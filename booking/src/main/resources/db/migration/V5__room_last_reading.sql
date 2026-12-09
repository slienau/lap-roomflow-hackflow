-- Latest processed sensor reading per room, written only by the sensors.occupancy consumer
-- (docs/services/booking.md#data-model). The no-show sweep compares it with a booking's window end.
-- No foreign key to room_replica: a reading can arrive before its room (docs/events.md, consumer rule 6).
-- reading_at only moves forward: an older reading (e.g. historical readings) never moves it back.
CREATE TABLE room_last_reading (
    room_id    uuid        PRIMARY KEY,
    reading_at timestamptz NOT NULL
);

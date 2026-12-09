-- Transactional outbox (ADR 0004, docs/services/booking.md#events): every booking change inserts its event here in
-- the same transaction; the relay publishes unsent rows in id order and then sets sent_at.
-- payload is the event's JSON text, sent unchanged (ADR 0009), hence text and not jsonb.
-- Sent rows are kept; nothing deletes them.
CREATE TABLE outbox (
    id          bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id    uuid         NOT NULL UNIQUE,
    event_type  varchar(50)  NOT NULL,
    topic       varchar(255) NOT NULL,
    event_key   varchar(255) NOT NULL,
    payload     text         NOT NULL,
    created_at  timestamptz  NOT NULL,
    -- null = not yet acknowledged by the broker
    sent_at     timestamptz
);

-- The relay only ever reads unsent rows, ordered by id.
CREATE INDEX outbox_unsent_idx ON outbox (id) WHERE sent_at IS NULL;

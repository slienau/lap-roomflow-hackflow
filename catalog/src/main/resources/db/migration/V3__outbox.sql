-- Transactional outbox (docs/adr/0004-transactional-outbox.md): a room change and its event row commit together;
-- OutboxRelay publishes unsent rows to Kafka in id order and then sets sent_at.
CREATE TABLE outbox (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id   UUID         NOT NULL UNIQUE,
    event_type VARCHAR(50)  NOT NULL,
    topic      VARCHAR(100) NOT NULL,
    event_key  VARCHAR(100) NOT NULL,
    payload    TEXT         NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL,
    sent_at    TIMESTAMPTZ
);

-- The relay only ever looks for unsent rows, oldest first.
CREATE INDEX outbox_unsent ON outbox (id) WHERE sent_at IS NULL;

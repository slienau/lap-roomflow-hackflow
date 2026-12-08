---
status: accepted
---

# Producers publish through a transactional outbox

Catalog and Booking write each state change and an `outbox` row in the same database transaction; a scheduled relay publishes unsent rows to Kafka in insertion order and marks them sent. Publishing directly after commit is simpler, but a crash or broker hiccup between commit and publish silently loses the event, and "no lost events" is graded (25 % messaging, restart requirement). The outbox also publishes seed data for free: the seed migration inserts outbox rows next to the rooms.

## Considered options

- Publish after commit (`@TransactionalEventListener(AFTER_COMMIT)`): fallback if time runs out; can lose events.
- Kafka transactions synchronized with the DB transaction: still not atomic across two systems and harder to reason about.

## Consequences

The relay can publish a row twice (crash after send, before marking sent). Consumers are idempotent anyway, so this is harmless. Relay poll interval ~500 ms adds that much latency to every event.

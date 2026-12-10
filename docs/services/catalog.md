# Work package: catalog-service

**Owner:** Person 1 (also owns [gateway](./gateway.md)) · **Folder:** `./catalog` · **Database:** `catalog-db`

## Responsibility

Source of truth for Buildings and Rooms. Publishes every room change on `catalog.rooms`. Knows nothing about bookings or occupancy.

## API

| Method | Path | Notes |
|---|---|---|
| `GET` | `/buildings` | All buildings. |
| `POST` | `/buildings` | Body: `name`, `address`. |
| `GET` | `/buildings/{id}` | |
| `PUT` | `/buildings/{id}` | |
| `DELETE` | `/buildings/{id}` | `409 BUILDING_NOT_EMPTY` while the building still has rooms. |
| `GET` | `/rooms?buildingId=&minCapacity=&type=` | All filters optional and combinable. |
| `POST` | `/rooms` | Body: `buildingId`, `name`, `capacity`, `type`, `equipment`. Unknown `buildingId` → 400. |
| `GET` | `/rooms/{id}` | |
| `PUT` | `/rooms/{id}` | Publishes `ROOM_UPDATED`. |
| `DELETE` | `/rooms/{id}` | Hard delete, publishes `ROOM_DELETED`. Booking cancels the room's bookings that are not checked in and have not ended, on its own. |

Validation: `name` non-blank (≤ 100 chars), `address` non-blank, `capacity` 1–1000, `type` ∈ `LECTURE`/`LAB`/`MEETING`, `equipment` required, a list of non-blank strings (`[]` for none). Room names are unique within a building (409 otherwise, without a `code`: [api.md](../api.md#error-body)).

Conventions: [`api.md`](../api.md).

## Data model

- `building(id, name, address)`
- `room(id, building_id → building, name, capacity, type, equipment text[])`
- `outbox(id, event_id, event_type, topic, event_key, payload, created_at, sent_at)`: one row per event, published by a relay in `id` order and marked sent after the broker acknowledged it; see [ADR 0004](../adr/0004-transactional-outbox.md)

Persistence: Spring Data JPA, schema managed by Flyway.

## Events

Produces `ROOM_CREATED`, `ROOM_UPDATED`, `ROOM_DELETED` on `catalog.rooms` ([`events.md`](../events.md)). Consumes nothing.

## Configuration

`OUTBOX_POLL_INTERVAL` (default `PT0.5S`, see [`architecture.md`](../architecture.md#shared-configuration-variables)), database and Kafka settings.

## Seed data

A Flyway migration inserts **2 buildings and 12 rooms** with fixed UUIDs, plus one outbox row per room, so `ROOM_CREATED` is published for every seed room on first start. Fixed IDs:

- Buildings: `00000000-0000-4000-a000-0000000000b1` (Main Building), `…-0000000000b2` (Lab Building).
- Rooms: `00000000-0000-4000-a000-000000000101` … `…-000000000112`. Mix of types and capacities (e.g. 2 lecture halls 80–150, 4 labs 20–30, 6 meeting rooms 4–12).

The migration runs exactly once (Flyway history), so restarts do not duplicate seed data or events.

## Acceptance criteria

- [x] All endpoints work through the gateway and appear in OpenAPI with examples.
- [x] Invalid input returns 400 Problem Details listing every invalid field.
- [x] Room filters work alone and combined.
- [x] First `docker compose up` publishes 12 `ROOM_CREATED` events; a restart publishes none.
- [x] Create/update/delete of a room each publish exactly one event with key = `roomId`.
- [x] Killing the broker during a room update does not lose the event (outbox relay retries).

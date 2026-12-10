# REST API Conventions

Every REST service follows these rules. The endpoints themselves are listed in each service's work package under [`services/`](./services/).

## Paths

Clients call the gateway at `http://localhost:8000/api/...` (or the dashboard's same-origin proxy at `http://localhost:8080/api/...`). The gateway strips `/api` and routes by prefix:

| Gateway path | Service | Service path |
|---|---|---|
| `/api/buildings/**`, `/api/rooms/**` | catalog-service | `/buildings/**`, `/rooms/**` |
| `/api/bookings/**` | booking-service | `/bookings/**` |
| `/api/analytics/**` | analytics-service | `/analytics/**` |
| `/api/docs/{service}` | each service | `/v3/api-docs` |

Services implement paths without the `/api` prefix.

## Requests and responses

- JSON only (`Content-Type: application/json`), field names in `camelCase`, enums in `UPPER_SNAKE_CASE`.
- Timestamps are ISO-8601 UTC instants with `Z`. Inputs with another offset are accepted and normalized to UTC.
- `POST` returns `201 Created` with the created resource and a `Location` header. `PUT` replaces the whole resource and returns `200` with it. `DELETE` returns `204`.
- `PUT` bodies contain all writable fields; `id`, `status` (except Booking's `CANCELLED`) and `createdAt` are server-controlled.
- List endpoints return a plain JSON array. Filters are optional query parameters; an unknown filter value of the right type simply matches nothing.
- No pagination: data volumes are small.
- One endpoint is not a JSON response: `GET /api/analytics/stream` is a Server-Sent Events stream (`text/event-stream`) of change signals for the dashboard. It is added by the [live updates extension](./services/live-updates.md#stream-contract), which defines it.

## Status codes

| Code | When |
|---|---|
| `400 Bad Request` | Malformed JSON, missing or invalid fields (Bean Validation), invalid query parameter types, references to unknown entities inside a body (e.g. unknown `roomId` on a booking), changing an immutable field (a booking's `roomId`). |
| `401` / `403` | Only when auth is enabled ([Keycloak extension](./services/keycloak.md)): missing/invalid token, or wrong role. Returned by the gateway. |
| `404 Not Found` | The resource in the path does not exist. |
| `409 Conflict` | A business rule rejects the request: booking overlap, capacity exceeded, deleting a building that still has rooms, illegal status transition, a room name that already exists in its building. |
| `500` | Bugs only. Never used for expected failures. |
| `503 Service Unavailable` | Returned by the gateway when the target service is down or restarting (connection refused, host not found), or, with auth on, when Keycloak cannot be reached to check a token ([keycloak.md](./services/keycloak.md#authentication-with-keycloak)). Problem Details body; retry later. (Nginx in front of the gateway answers `502` when the gateway itself is down.) |

## Error body

All 4xx/5xx responses from services use [RFC 9457 Problem Details](https://www.rfc-editor.org/rfc/rfc9457) (`application/problem+json`), which Spring supports natively (`ProblemDetail`):

```json
{
  "title": "Bad Request",
  "status": 400,
  "detail": "Request validation failed",
  "instance": "/bookings",
  "errors": [
    { "field": "expectedAttendees", "message": "must be greater than or equal to 1" }
  ]
}
```

- `type` is optional. The services leave it out, which RFC 9457 defines as `about:blank`; the gateway's `401` and `403` write `"type": "about:blank"`.
- `detail` is a human-readable sentence that explains the failure, e.g. `"Room A-101 is already booked from 10:00 to 11:30 (booking 7a2b…)"`.
- `instance` is the request path as the answering service sees it: with the `/api` prefix from catalog and the gateway (`/api/rooms`), without it from booking and analytics (`/bookings`).
- `errors` is present only for validation failures and lists every invalid field. One exception: a value that cannot be read into its type (e.g. a malformed UUID, time or number, or an unknown enum value) stops reading the body, so that 400 lists only this field, as `{ "field": "start", "message": "has an invalid value" }` (catalog words it `has an invalid value or type`); the other fields are checked once it is fixed. A body that is not JSON at all gets a 400 without `errors`. A query parameter of the wrong type gets a 400 whose `detail` names the parameter; only analytics also lists it in `errors`.
- Business-rule rejections add a stable machine-readable `code`: `BOOKING_OVERLAP`, `CAPACITY_EXCEEDED`, `BUILDING_NOT_EMPTY`, `ILLEGAL_STATUS_TRANSITION`, `UNKNOWN_ROOM`. One `409` has no `code`: a room name that already exists in its building ([catalog.md](./services/catalog.md#api)).

Implement this once per service in a `@RestControllerAdvice`; the project skill `rest-endpoint` describes the pattern.

## OpenAPI

- Each service generates its spec with springdoc-openapi at `/v3/api-docs`; the gateway serves it at `/api/docs/{service}` (catalog, booking, analytics).
- Swagger UI runs once, at the gateway: `http://localhost:8000/swagger-ui.html`, with the three specs selectable and no token needed to open it. In the specs it serves, the gateway sets the server to `/api` (the services would name their internal address) and adds an optional bearer scheme, so *Authorize* takes a Keycloak token for writes when `AUTH_ENABLED=true`.
- Every endpoint has a summary, documented query parameters, and documented `400`/`404`/`409` responses with the Problem Details schema.
- For the hand-in, the specs are exported to `openapi/<service>.yaml` in the repo ([infrastructure](./services/infrastructure.md)).

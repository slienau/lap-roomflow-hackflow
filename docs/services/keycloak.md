# Work package: Keycloak authentication (extension)

**Owner:** _tbd_ · **Folders:** `./gateway` (security config), `./keycloak` · **Host port:** 8180 · **Starts:** after M2, once every required acceptance criterion is green ([PLAN.md](../PLAN.md))

Until this package is done, `AUTH_ENABLED` defaults to `false` and the `keycloak` container is not part of `docker-compose.yml`.

## Authentication with Keycloak

Decision and trade-offs: [ADR 0007](../adr/0007-auth-at-the-gateway.md).

- The [gateway](./gateway.md) becomes an OAuth2 resource server (Spring Security, servlet stack) and validates JWTs. Services do not validate tokens.
- `AUTH_ENABLED=false` turns all checks off, so a broken auth setup never blocks the required demo.
- **Rule: reads are public, writes need a role.**

| Request | Required role |
|---|---|
| any `GET` (incl. `/api/docs/**`) | none |
| `POST`/`PUT`/`DELETE` on `/api/buildings/**`, `/api/rooms/**` | `admin` |
| `POST`/`PUT`/`DELETE` on `/api/bookings/**` | `user` or `admin` |

- Missing/invalid token → 401, wrong role → 403, both as Problem Details.
- Roles are Keycloak **realm roles**, read from the `realm_access.roles` claim.
- When this package is done, `AUTH_ENABLED` defaults to `true` and the demo script fetches a token first; it must still run with `AUTH_ENABLED=false`.

## Keycloak setup

- Runs in dev mode with `--import-realm`; `./keycloak/roomflow-realm.json` defines realm `roomflow`, roles `admin` and `user`, a public client `roomflow-cli` with direct access grants (used by the demo script), and two demo users. Their passwords are test values defined in `.env.example`, never real credentials.
- **Issuer gotcha:** tokens fetched from the host carry `iss = http://localhost:8180/realms/roomflow`, but the gateway reaches Keycloak as `http://keycloak:8080`. Set Keycloak's public hostname to `http://localhost:8180`, configure the gateway with an explicit **JWK set URI** on the internal hostname, and validate the issuer against the public URL. Check the current Keycloak hostname docs; this is the usual time sink.
- **Healthcheck gotcha:** the Keycloak image ships without `curl`. Enable the health endpoint and probe it with a shell TCP/HTTP check, or the dependent `depends_on: service_healthy` never turns green.

## Acceptance criteria

- [ ] With auth on: `GET` works anonymously, room creation without token → 401, as `user` → 403, as `admin` → 201.
- [ ] With `AUTH_ENABLED=false` the demo script runs without tokens.
- [ ] Keycloak becomes healthy and imports the realm on a clean `docker compose up --build`.

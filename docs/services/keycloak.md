# Work package: Keycloak authentication (extension)

**Owner:** _tbd_ · **Folders:** `./gateway` (security config), `./keycloak` · **Host port:** 8180 · **Starts:** as soon as the issues it depends on are closed ([PLAN.md](../PLAN.md#extensions))

The `keycloak` container is part of `docker-compose.yml`. The gateway checks tokens, and `AUTH_ENABLED` defaults to `true`; no container depends on Keycloak.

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
- Keycloak cannot be reached when a token must be checked → `503` Problem Details ([api.md](../api.md#status-codes)), not `500`.
- Roles are Keycloak **realm roles**, read from the `realm_access.roles` claim.
- `AUTH_ENABLED` defaults to `true`; the demo script fetches a token when the gateway asks for one, and still runs with `AUTH_ENABLED=false`.

### How the gateway checks tokens

- `SecurityConfig` in the gateway: with `AUTH_ENABLED=false` one rule allows every request and no token is read, not even a broken one. With `true`: `GET` is public (also `/actuator/health`), the role table above applies, and any other write (a path without a route) needs at least a valid token.
- Spring Boot's resource server (`spring-boot-starter-security-oauth2-resource-server`) validates signature, expiry and issuer. `jwk-set-uri` = `${KEYCLOAK_URL}/realms/roomflow/protocol/openid-connect/certs` (internal, default `http://keycloak:8080`), `issuer-uri` = `${KEYCLOAK_PUBLIC_URL}/realms/roomflow`. Because the JWK set URI is set, Spring never calls Keycloak's discovery endpoint and fetches the keys only when it checks the first token, so the gateway starts without Keycloak.
- The gateway keeps Keycloak's keys in memory for about 5 minutes (Spring's default JWK cache). While it has them, writes keep working when Keycloak stops; a token with an unknown key id makes it fetch the keys again. After `docker compose up --force-recreate keycloak` (new signing keys) tokens signed with the old key are still accepted until that cache expires or a token with the new key makes the gateway fetch the keys again (checked in Docker).
- `KeycloakRealmRoleConverter` turns `realm_access.roles` into Spring roles (`admin` → `ROLE_admin`). Client roles (`resource_access`) do not count. The user name in logs is `preferred_username`.
- A token that is sent is always checked: an expired or invalid token is refused with `401` even on a `GET`. Clients send tokens only with writes (the dashboard sends none).
- Errors are Problem Details from `ProblemDetailsAuthHandler`, with Spring's `WWW-Authenticate: Bearer …` header: `401` without a token or with an invalid/expired one, `403` with a valid token but the wrong role. If Keycloak cannot be reached when a token must be checked, the answer is `503` (the same meaning as a service that is down, [api.md](../api.md#status-codes)) instead of a `500`.
- Tests without Docker: `GatewaySecurityTest` signs tokens with `FakeKeycloak`, a small HTTP server that publishes its key at Keycloak's JWK path; `KeycloakUnavailableTest` covers a Keycloak that is down. The flow was also checked by hand against a real Keycloak 26.8.2 with the realm file of this repo.

Try it with the stack running (token command below):

```bash
curl -i -X POST localhost:8000/api/rooms -H 'Content-Type: application/json' -d '{}'          # 401
curl -i -X POST localhost:8000/api/rooms -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"buildingId":"…","name":"Auth Test","capacity":10,"type":"MEETING","equipment":[]}'   # 403 as demo-user, 201 as demo-admin
```

## Keycloak setup

- Runs in dev mode with `--import-realm`; `./keycloak/roomflow-realm.json` defines realm `roomflow`, roles `admin` and `user`, a public client `roomflow-cli` with direct access grants (used by the demo script), and two demo users. Their passwords are test values defined in `.env.example`, never real credentials.
- **Issuer gotcha:** tokens fetched from the host carry `iss = http://localhost:8180/realms/roomflow`, but the gateway reaches Keycloak as `http://keycloak:8080`. Set Keycloak's public hostname to `http://localhost:8180`, configure the gateway with an explicit **JWK set URI** on the internal hostname, and validate the issuer against the public URL. Check the current Keycloak hostname docs; this is the usual time sink.
- **Healthcheck gotcha:** the Keycloak image ships without `curl`. Enable the health endpoint and probe it with a shell TCP/HTTP check, or `docker compose up --wait` never finishes.

### How it is set up

- Image `quay.io/keycloak/keycloak:26.8.2`, `start-dev --import-realm`, host port `8180:8080`. Dev mode keeps its data inside the container: a fresh container (clean `docker compose up`) imports the realm; a restarted one keeps it and skips the import. After editing `keycloak/roomflow-realm.json`, run `docker compose up -d --force-recreate keycloak`.
- `KC_HOSTNAME=${KEYCLOAK_PUBLIC_URL}` (default `http://localhost:8180`), so every token has `iss = http://localhost:8180/realms/roomflow`, also when fetched inside the network. `KC_HOSTNAME_BACKCHANNEL_DYNAMIC=true` keeps internal URLs on `http://keycloak:8080`; the gateway's JWK set URI is `http://keycloak:8080/realms/roomflow/protocol/openid-connect/certs`.
- Health is on the management port `9000` (not published). The healthcheck sends `GET /health/ready` with bash `/dev/tcp` and requires `"UP"`: Keycloak opens its ports while it is still starting, so an open port alone would turn healthy before the realm is imported.
- No service has `depends_on: keycloak`, so a broken Keycloak never stops the required services from starting, and `demo/demo.sh` checks only those. `docker compose up --wait` and `scripts/restart-test.sh` do wait for its healthcheck: if Keycloak cannot start (e.g. port 8180 is taken), they report it unhealthy while the rest of the stack runs. The gateway must fetch the signing keys only when it first needs them, not at startup.
- The demo users need e-mail, first and last name: without them Keycloak's user profile rejects the password grant with "Account is not fully set up". Their passwords come from `KEYCLOAK_DEMO_ADMIN_PASSWORD` / `KEYCLOAK_DEMO_USER_PASSWORD` through `${...}` placeholders in the realm file, which Keycloak resolves at import.

| User | Realm role | Password (`.env.example`) |
|---|---|---|
| `demo-admin` | `admin` | `KEYCLOAK_DEMO_ADMIN_PASSWORD`, default `admin` |
| `demo-user` | `user` | `KEYCLOAK_DEMO_USER_PASSWORD`, default `user` |
| `admin` (master realm, admin console only) | — | `KEYCLOAK_ADMIN_PASSWORD`, default `admin` |

Fetch a token from the host (access tokens live 30 minutes):

```bash
curl -s http://localhost:8180/realms/roomflow/protocol/openid-connect/token \
  -d grant_type=password -d client_id=roomflow-cli \
  -d username=demo-admin -d password=admin | jq -r .access_token
```

## Acceptance criteria

- [x] With auth on: `GET` works anonymously, room creation without token → 401, as `user` → 403, as `admin` → 201.
- [x] With `AUTH_ENABLED=false` the demo script runs without tokens.
- [x] Keycloak becomes healthy and imports the realm on a clean `docker compose up --build`.

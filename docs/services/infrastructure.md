# Work package: infrastructure and integration

**Owner:** Person 5 (also owns [simulator](./simulator.md) and [notification](./notification.md)) · **Files:** `docker-compose.yml`, `.env.example`, `kafka/`, `openapi/`, CI

Deployment is 20 % of the grade and everybody's integration point. On day 1 this is the critical path: nobody can integrate before the walking skeleton is up.

## docker-compose.yml

- One service per container listed in [`architecture.md`](../architecture.md#containers), with named volumes for every database.
- **Healthchecks everywhere.** Spring services expose `/actuator/health`; databases use `pg_isready`; Kafka uses a broker API call from its own CLI tools.
- `depends_on` with `condition: service_healthy` for broker and databases, and `condition: service_completed_successfully` for `kafka-init`.
- Only dashboard (8080), gateway (8000), Keycloak (8180), MailHog UI (8025) and optional Kafka UI (8090) get host ports. Spring services listen on `8080` inside their container, so the gateway is mapped `8000:8080` ([container ports](../architecture.md#containers)).
- `restart: unless-stopped` for services, so a service that starts before Kafka is fully ready recovers by itself.

## Kafka

- Single broker in KRaft mode (no ZooKeeper), official Apache Kafka image.
- `kafka-init`: a one-shot container from the same image that runs `kafka-topics.sh --create --if-not-exists` for the 3 topics and their 3 `.DLT` topics, 3 partitions each, then exits 0. Topic list: [`events.md`](../events.md#topics).
- `auto.create.topics.enable=false`.

## Configuration

- `.env.example` is committed and documents every variable; `.env` is git-ignored. Compose reads `.env` automatically, and every variable has a working default in `docker-compose.yml` (`${VAR:-default}`), so a clean clone starts without creating `.env`.
- Shared variables: [`architecture.md`](../architecture.md#shared-configuration-variables). Credentials (DB passwords, Keycloak admin, demo users) are test values.

## Dockerfiles (convention for all Spring services)

- Multi-stage: Maven + JDK build stage (dependency layer cached via `mvn dependency:go-offline` before copying `src`), then a slim JRE runtime stage running as a non-root user.
- The runtime image must contain whatever the healthcheck calls (`curl` or `wget`); slim JRE images often ship without them.
- Each service folder is its own build context; nothing is shared across folders ([ADR 0003](../adr/0003-contracts-as-json-examples.md)).

## OpenAPI export

A script `scripts/export-openapi.sh` fetches `/api/docs/{service}` from the running stack and writes `openapi/{catalog,booking,analytics}.yaml` for the hand-in.

## CI (nice to have)

A GitHub Actions workflow that runs `mvn verify` per service and `docker compose config` on every PR. Keeps `main` green while five people merge.

## Acceptance criteria

- [ ] `git clone` + `docker compose up --build` on a machine without any images starts everything healthy, with no manual step.
- [ ] `docker compose down -v && docker compose up --build` works repeatedly.
- [ ] `docker compose restart booking-service` (and every other service) loses no events.
- [ ] All six topics exist with 3 partitions before any service starts.
- [ ] `grep` finds no URL, password or interval hard-coded in service code.

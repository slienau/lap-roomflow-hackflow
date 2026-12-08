# analytics-service

Builds its read model only from events (`catalog.rooms`, `bookings.events`, `sensors.occupancy`) and serves the dashboard KPIs. Work package: [`docs/services/analytics.md`](../docs/services/analytics.md).

- Build and test: `./mvnw verify` (needs Docker: tests use Testcontainers PostgreSQL + Kafka)
- Run in the stack: `docker compose up --build -d analytics-service` from the repo root
- Logs: `docker compose logs -f analytics-service`
- Through the gateway: `curl localhost:8000/api/analytics/kpis`, OpenAPI at `localhost:8000/api/docs/analytics`

Config comes only from env vars, all visible as `${VAR:default}` in `src/main/resources/application.yaml`; new ones also go into `docker-compose.yml` and `.env.example`. Persistence is `JdbcClient` with plain SQL (ADR 0002); schema changes are new Flyway migrations in `src/main/resources/db/migration/`. Consumer group id is fixed: `analytics-service`.

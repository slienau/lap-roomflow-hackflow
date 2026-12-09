# notification-service

Consumes `bookings.events` and `catalog.rooms` (for room names) and sends e-mails through MailHog. No REST API besides actuator health. Work package: [`docs/services/notification.md`](../docs/services/notification.md).

- Build and test: `./mvnw verify` (needs Docker: tests use Testcontainers PostgreSQL + Kafka)
- Run in the stack: `docker compose up --build -d notification-service notification-db mailhog` from the repo root
- Logs: `docker compose logs -f notification-service`
- MailHog UI: http://localhost:8025

Config comes only from env vars, all visible as `${VAR:default}` in `src/main/resources/application.yaml`; new ones also go into `docker-compose.yml` and `.env.example`. Persistence is `JdbcClient` with plain SQL (ADR 0002); schema changes are new Flyway migrations in `src/main/resources/db/migration/`. Consumer group id is fixed: `notification-service`.

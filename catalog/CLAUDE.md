# catalog-service

Owns buildings and rooms; publishes `catalog.rooms`. Work package: [`docs/services/catalog.md`](../docs/services/catalog.md).

- Build and test: `./mvnw verify` (needs Docker: tests use Testcontainers PostgreSQL + Kafka)
- Run in the stack: `docker compose up --build -d catalog-service` from the repo root
- Logs: `docker compose logs -f catalog-service`
- Through the gateway: `curl localhost:8000/api/rooms`, OpenAPI at `localhost:8000/api/docs/catalog`

Config comes only from env vars, all visible as `${VAR:default}` in `src/main/resources/application.yaml`; new ones also go into `docker-compose.yml` and `.env.example`. Schema changes are new Flyway migrations in `src/main/resources/db/migration/`.

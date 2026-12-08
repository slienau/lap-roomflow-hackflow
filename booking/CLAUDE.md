# booking-service

Owns bookings, check-in and no-show; consumes `catalog.rooms` and `sensors.occupancy`, publishes `bookings.events`. Work package: [`docs/services/booking.md`](../docs/services/booking.md).

- Build and test: `./mvnw verify` (needs Docker: tests use Testcontainers PostgreSQL + Kafka)
- Run in the stack: `docker compose up --build -d booking-service` from the repo root
- Logs: `docker compose logs -f booking-service`
- Through the gateway: `curl localhost:8000/api/bookings`, OpenAPI at `localhost:8000/api/docs/booking`

Config comes only from env vars, all visible as `${VAR:default}` in `src/main/resources/application.yaml`; new ones also go into `docker-compose.yml` and `.env.example`. Schema changes are new Flyway migrations in `src/main/resources/db/migration/`. Consumer group id is fixed: `booking-service`.

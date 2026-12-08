# sensor-simulator

Publishes simulated occupancy readings on `sensors.occupancy`; learns rooms and bookings from `catalog.rooms` and `bookings.events`. Work package: [`docs/services/simulator.md`](../docs/services/simulator.md).

- Build and test: `./mvnw verify` (needs Docker: tests use Testcontainers Kafka)
- Run in the stack: `docker compose up --build -d sensor-simulator` from the repo root
- Logs: `docker compose logs -f sensor-simulator`
- No REST API and no gateway route; only actuator health inside the container.

Config comes only from env vars, all visible as `${VAR:default}` in `src/main/resources/application.yaml`; new ones also go into `docker-compose.yml` and `.env.example`. No database: state is rebuilt from the topics on every start.

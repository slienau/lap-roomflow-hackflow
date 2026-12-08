# gateway

Single synchronous entry point: routes `/api/*` to catalog, booking and analytics (Spring Cloud Gateway Server Web MVC). Work package: [`docs/services/gateway.md`](../docs/services/gateway.md); routes: [`docs/api.md#paths`](../docs/api.md#paths).

- Build and test: `./mvnw verify` (no Docker needed: the routing test uses a local stub server)
- Run in the stack: `docker compose up --build -d gateway` from the repo root
- Try it: `curl -i localhost:8000/api/rooms`, `curl localhost:8000/api/docs/catalog`, `curl localhost:8000/actuator/health`

Routes live in `src/main/resources/application.yaml` under `spring.cloud.gateway.server.webmvc.routes`; targets come only from `CATALOG_URL`, `BOOKING_URL`, `ANALYTICS_URL`. Check Spring Cloud Gateway docs via Context7 before changing routes or adding security.

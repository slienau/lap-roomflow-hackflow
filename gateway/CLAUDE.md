# gateway

Single synchronous entry point: routes `/api/*` to catalog, booking and analytics (Spring Cloud Gateway Server Web MVC). Work package: [`docs/services/gateway.md`](../docs/services/gateway.md); routes: [`docs/api.md#paths`](../docs/api.md#paths).

- Build and test: `./mvnw verify` (no Docker needed: the tests use local stub servers for the services and for Keycloak)
- Run in the stack: `docker compose up --build -d gateway` from the repo root
- Try it: `curl -i localhost:8000/api/rooms`, `curl localhost:8000/api/docs/catalog`, `curl localhost:8000/actuator/health`, Swagger UI at http://localhost:8000/swagger-ui.html

Token checks (`AUTH_ENABLED`, default `true`): `SecurityConfig`, `KeycloakRealmRoleConverter`, `ProblemDetailsAuthHandler`; rules in [`docs/services/keycloak.md`](../docs/services/keycloak.md#how-the-gateway-checks-tokens). Writes need a token: `curl -X POST … -H "Authorization: Bearer $TOKEN"` (token command in keycloak.md); `AUTH_ENABLED=false docker compose up -d --no-deps gateway` switches the checks off (`--no-deps`: only the gateway is recreated, so booking-service keeps its `CHECKIN_WINDOW`).

Routes live in `src/main/resources/application.yaml` under `spring.cloud.gateway.server.webmvc.routes`; targets come only from `CATALOG_URL`, `BOOKING_URL`, `ANALYTICS_URL`. Check Spring Cloud Gateway docs via Context7 before changing routes or adding security.

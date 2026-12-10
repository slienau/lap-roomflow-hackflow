# Work package: gateway

**Owner:** Person 1 (also owns [catalog](./catalog.md)) · **Folder:** `./gateway` · **Host port:** 8000

## Responsibility

The single synchronous entry point required by the spec: it routes `/api/*` from the dashboard and API clients to the services. Authentication is added later by the [Keycloak extension](./keycloak.md).

## Implementation

- Spring Cloud Gateway, **Server Web MVC** variant (starter `org.springframework.cloud:spring-cloud-starter-gateway-server-webmvc`). It runs on the servlet stack like every other service, so Spring Security is configured the same way when the Keycloak extension is added. Check the current docs via Context7 before changing routes.
- Routes and prefix stripping are listed in [`api.md`](../api.md#paths), configured under `spring.cloud.gateway.server.webmvc.routes` with `StripPrefix=1`.
- Route targets come from env vars (`CATALOG_URL`, `BOOKING_URL`, `ANALYTICS_URL`).
- `trusted-proxies: ".*"` makes the gateway send `X-Forwarded-Host/-Proto/-Prefix` to the services, so their `Location` headers point at `/api/...` on the gateway. Each service honours them with `server.request.header.forwarded.strategy: framework` and `use-prefix: true` (see the `rest-endpoint` skill).
- A target service that cannot be reached (down or restarting) gives `503` Problem Details, not `500` ([api.md](../api.md#status-codes)).
- Checks Keycloak tokens when `AUTH_ENABLED=true` (the default): reads are public, writes need a realm role. Rules, configuration and error responses: [keycloak.md](./keycloak.md#how-the-gateway-checks-tokens).
- The [live updates extension](./live-updates.md#gateway-passing-the-stream-through) sends a Server-Sent Events stream through the analytics route. It needs no route of its own, but the response must reach the client unbuffered.
- Serves Swagger UI at `/swagger-ui.html` (springdoc `springdoc-openapi-starter-webmvc-ui`, configured under `springdoc.swagger-ui.urls`) for the three specs at `/api/docs/{service}`. `OpenApiSpecFilter` sets each spec's server to `/api` and adds an optional bearer scheme for *Authorize* ([api.md](../api.md#openapi)). The gateway's own `/v3/api-docs` stays on, because springdoc's UI needs it, but lists no paths.
- Built as part of the [walking skeleton](./infrastructure.md#walking-skeleton).

## Acceptance criteria

- [x] All routes from `api.md` work; services have no host ports.
- [x] Route targets come only from env vars.

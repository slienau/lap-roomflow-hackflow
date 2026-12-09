---
name: rest-endpoint
description: How a RoomFlow REST endpoint is built — controller, request/response records with Bean Validation, service with business rules, RFC 9457 Problem Details advice (errors list, 404, 409 with code), springdoc annotations with examples, Location headers behind the gateway, and the MockMvc + Testcontainers test. Use this whenever you add or change an endpoint, a request/response body, an error response or an exception handler in catalog, booking or analytics — even if the request doesn't say "rest-endpoint".
---

# rest-endpoint

The reference implementation is catalog's buildings CRUD (issue #11): `catalog/src/main/java/it/lap/roomflow/catalog/building/` and `catalog/.../error/`. Copy it rather than re-deriving.

The binding rules live in the docs; this skill is the how-to. If they disagree, the docs win:
- [`docs/api.md`](../../../docs/api.md): paths, status codes, error body, error codes, OpenAPI rules
- the service's work package in `docs/services/<service>.md`: endpoints, fields, validation limits
- [`docs/guidelines.md`](../../../docs/guidelines.md#rest-endpoints): packages, injection, records, transactions

Changing a path, field, status or error code is a contract change: stop and tell the user (CLAUDE.md#contract-changes).

## Files per feature

Package by feature: `it.lap.roomflow.<service>.<feature>`, e.g. `catalog.building`.

| File | Role |
|---|---|
| `<Entity>.java` | JPA entity (class, not record), `protected` no-arg constructor for JPA, no public setters; a package-private `update(...)` for PUT. |
| `<Entity>Repository.java` | `JpaRepository<Entity, UUID>`, plus `@Query` methods the rules need. |
| `<Entity>Request.java` | Record for the POST/PUT body. Bean Validation on each field (`@NotBlank`, `@Size`, `@Min/@Max`, `@NotNull`), `@Schema(example = …)` on each field. No `id`, no server-controlled fields. Every writable field is required (`@NotNull`), lists too (`[]` for none): api.md says PUT bodies contain all writable fields. |
| `<Entity>Response.java` | Record returned to clients, with `id`; static `from(entity)` factory. Never return the entity itself. |
| `<Entity>Service.java` | Business rules and `@Transactional` (read-only for reads). Throws `NotFoundException` / `BusinessRuleException`; never builds HTTP responses. Logs IDs at `INFO`. |
| `<Entity>Controller.java` | HTTP only: mapping, `@Valid @RequestBody`, status codes, `Location`. springdoc `@Tag`, `@Operation(summary)`, one `@ApiResponse` per error status with an example. |

Once per service, in `<service>.error`:

| File | Role |
|---|---|
| `ApiExceptionHandler` | `@RestControllerAdvice extends ResponseEntityExceptionHandler`. Overrides `handleMethodArgumentNotValid` to add `errors: [{field, message}]` for **every** invalid field; overrides `handleExceptionInternal` to set `instance` to the request path; `@ExceptionHandler`s map `NotFoundException` → 404 and `BusinessRuleException` → 409 with `code`; a fallback `@ExceptionHandler(Exception.class)` logs at `ERROR` and returns a generic 500 Problem Details (`detail: "Unexpected error"`, never the exception message), so even bugs keep the error format. Also overrides `handleHttpMessageNotReadable`: a field with the wrong JSON type or an unknown enum value (`"type": "KITCHEN"`) is listed in `errors` by its path; broken JSON stays a plain 400. Wrong path/query types are already 400 via the base class. |
| `NotFoundException` | The resource in the path does not exist → 404. |
| `BusinessRuleException(code, message)` | A rule rejects the request → 409 with a stable `code` from `api.md` (`BUILDING_NOT_EMPTY`, `BOOKING_OVERLAP`, …). For 400 codes such as `UNKNOWN_ROOM`, add a sibling exception mapped to 400 with `code`. |
| `InvalidFieldException(field, message)` | A valid-looking field that references something unknown (`buildingId` of a room) → 400 with that field in `errors`. |
| `ProblemExamples` | String constants with example Problem Details bodies for `@ExampleObject`. |

`detail` is a full sentence naming the IDs involved, e.g. `"Building Main Building (…b1) still has rooms; delete them first"`.

## Status codes and headers

- List filters are optional `@RequestParam(required = false)`; one JPQL query with `(:param IS NULL OR …)` per filter handles every combination (`RoomRepository.search`). Sort lists (`ORDER BY name`) so they are stable.
- Error codes come only from `api.md`. If a business rule has none there (open case: duplicate room name, #69), don't invent one in code or here: raise it as a `contract-change` PR. Until it is decided, `new BusinessRuleException(message)` returns the 409 without `code`.
- `POST` → `201` + body + `Location` from `ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}")`.
- `PUT` → `200` + body (replaces all writable fields). `DELETE` → `204` (`@ResponseStatus(NO_CONTENT)`, `void`).
- Unknown ID in the path → `404`; unknown ID **inside a body** → `400` (api.md). A path ID that is not a UUID → `400`: document it on every `/{id}` endpoint (`ProblemExamples.INVALID_ID`).
- A rule checked before a write can race with a concurrent write (check "no rooms", then delete). Back it with a database constraint and turn the violation into the same 409: `delete(...)`, `flush()`, catch `DataIntegrityViolationException`, throw the `BusinessRuleException` (see `BuildingService.delete`). With two constraints on one insert, tell them apart by constraint name, because the failed transaction cannot run another query (`RoomService.saveAndFlush`). A PUT racing a DELETE on the same row fails with `OptimisticLockingFailureException` (0 rows updated); the advice maps it to 404.

### Location behind the gateway

Clients call `localhost:8000/api/...`, the service sees `/...`. Two settings make `Location` come out as `http://localhost:8000/api/<path>/<id>`:

- Gateway (`gateway/src/main/resources/application.yaml`): `spring.cloud.gateway.server.webmvc.trusted-proxies: ".*"`. Without it Spring Cloud Gateway sends no `X-Forwarded-*` headers at all.
- Service (`application.yaml`), Boot 4.2 property names (`server.forward-headers-strategy` is deprecated):

```yaml
server:
  request:
    header:
      forwarded:
        strategy: framework
        use-prefix: true   # honour X-Forwarded-Prefix: /api (off by default)
```

## Dependencies (pom.xml)

- `spring-boot-starter-validation`: without it `@Valid` and the constraints are silently ignored.
- `springdoc-openapi-starter-webmvc-api` (version in `<properties>`).
- Test: `spring-boot-starter-webmvc-test` for `@AutoConfigureMockMvc` (Boot 4 package `org.springframework.boot.webmvc.test.autoconfigure`).

## Tests

One integration test class per controller, e.g. `BuildingControllerTest`: `@Import(TestcontainersConfiguration.class) @SpringBootTest @AutoConfigureMockMvc`, inject `MockMvcTester`. Cover:

- the happy path create → read → list → update → delete,
- `400` listing every invalid field (`$.errors[*].field`) and `400` for malformed JSON,
- `404` for an unknown ID on GET, PUT and DELETE,
- each `409` rule, asserting `$.code`,
- `Location` with `X-Forwarded-Host` / `X-Forwarded-Prefix` headers,
- the endpoints and error codes appearing in `/v3/api-docs`.

Insert rows another feature owns with `JdbcClient` when its API does not exist yet. Tests share one database, so don't assert on list sizes.

## Gotchas

- `docs/guidelines.md`: no `null` from public methods, so an optional value on an exception or DTO getter is an `Optional`.
- Jackson accepts `1.5` for an `int` by default and rounds it down; `spring.jackson.deserialization.accept-float-as-int: false` makes it a 400.
- `MockMvcTester` header assertion is `headers().containsHeader(...)`, not `hasHeader`.
- `TestcontainersConfiguration` must be `public` to be imported from a feature package's test.
- Spring sets `instance` only in some paths; the advice sets it explicitly so every error body has it.
- Build with `./mvnw -B verify` (needs Docker).

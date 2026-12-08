---
status: accepted
---

# Spring Boot for every service

All Java services (catalog, booking, analytics, simulator, gateway, and later notification) use Spring Boot with Maven and the same Java LTS version. The team is strongest in it, and Spring Kafka ships retry and dead-letter handling, Spring Cloud Gateway covers routing and JWT validation, and springdoc generates OpenAPI. One stack means shared conventions, shared Claude Code skills, and anyone can review anyone's PR. The spec allows mixing languages; we deliberately do not.

## Pinned versions and conventions

- **Java 21** (LTS) and **Spring Boot 4**, with the Spring Cloud release train that matches it. The exact patch versions are pinned identically in every `pom.xml` by the walking skeleton.
- Maven with the Maven wrapper; one standalone Maven project per service plus a root aggregator `pom.xml` ([infrastructure](../services/infrastructure.md#build-layout)).
- `groupId` `it.lap.roomflow`, base package `it.lap.roomflow.<service>`.
- Persistence: Spring Data JPA in catalog and booking; `JdbcClient` with plain SQL in analytics; Flyway everywhere.
- Integration tests with Testcontainers.

## Consequences

Spring Boot 4 brings Jackson 3, renamed starters and Spring Kafka 4, which differ from most examples people (and Claude) remember. Check Boot, Spring Kafka and Spring Cloud Gateway APIs through Context7 before writing code against them.

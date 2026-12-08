# spring-service templates

Placeholders:

| Placeholder | Meaning | Example |
|---|---|---|
| `<svc>` | folder, artifactId, package segment, DB name | `notification` |
| `<Svc>` | class prefix | `Notification` |
| `<SVC>` | env var prefix | `NOTIFICATION` |
| `<name>` | compose service name, from the containers table in `docs/architecture.md`; also `spring.application.name` and the consumer `group-id` | `notification-service` (but `sensor-simulator`, `gateway`) |
| `<boot-version>`, `<springdoc-version>`, `<archunit-version>`, `<spring-cloud-version>`, `<postgres-image>`, `<kafka-image>` | the current values from [`docs/services/infrastructure.md#pinned-versions`](../../../../docs/services/infrastructure.md#pinned-versions), or copied from `catalog/pom.xml` and `docker-compose.yml` | |

Versions are deliberately not written here, so a version bump only touches `infrastructure.md` and the projects.

## Contents
- pom.xml dependency variants
- application.yaml variants
- Tests
- CLAUDE.md
- docker-compose entry and .env.example

## pom.xml

Skeleton (copy `catalog/pom.xml` and adjust `artifactId`, `name`, `description` and dependencies):

```xml
<parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version><boot-version></version>
    <relativePath/>
</parent>
<groupId>it.lap.roomflow</groupId>
<artifactId><svc></artifactId>
<version>0.0.1-SNAPSHOT</version>
<properties>
    <java.version>21</java.version>
    <springdoc.version><springdoc-version></springdoc.version>   <!-- only if REST -->
    <archunit.version><archunit-version></archunit.version>
</properties>
```

Dependencies by need (all versions managed by Boot unless shown):

| Need | Dependencies |
|---|---|
| Always | `spring-boot-starter-webmvc` (except the gateway, see below), `spring-boot-starter-actuator`; test: `spring-boot-starter-test`, `com.tngtech.archunit:archunit-junit6` `${archunit.version}` |
| PostgreSQL + Flyway | `spring-boot-starter-flyway`, `org.flywaydb:flyway-database-postgresql`, `org.postgresql:postgresql` (runtime); test: `spring-boot-testcontainers`, `org.testcontainers:testcontainers-junit-jupiter`, `org.testcontainers:testcontainers-postgresql` |
| + JPA (catalog, booking) | `spring-boot-starter-data-jpa` |
| + plain SQL (analytics) | `spring-boot-starter-jdbc` |
| Kafka | `spring-boot-starter-kafka`; test: `spring-boot-testcontainers`, `testcontainers-junit-jupiter`, `org.testcontainers:testcontainers-kafka` |
| REST API with OpenAPI | `org.springdoc:springdoc-openapi-starter-webmvc-api` `${springdoc.version}` |
| Mail (notification) | `spring-boot-starter-mail` |
| Spring Cloud (gateway) | `org.springframework.cloud:spring-cloud-starter-gateway-server-webmvc` (brings Spring MVC, so no separate `spring-boot-starter-webmvc`); import `org.springframework.cloud:spring-cloud-dependencies` `<spring-cloud-version>` (`pom`, `import`) in `dependencyManagement` |

Build: only `spring-boot-maven-plugin`.

## application.yaml

```yaml
# Every value a deployment may change comes from an env var: ${VAR:default}.
# Defaults match docker-compose.yml; secrets default to empty, never to a real value.
spring:
  application:
    name: <name>
  # --- with a database
  datasource:
    url: ${DB_URL:jdbc:postgresql://<svc>-db:5432/<svc>}
    username: ${DB_USER:<svc>}
    password: ${DB_PASSWORD:}
  jpa:                       # JPA services only
    open-in-view: false
    hibernate:
      ddl-auto: validate     # Flyway owns the schema
  # --- with Kafka
  kafka:
    bootstrap-servers: ${KAFKA_BOOTSTRAP_SERVERS:broker:9092}
    consumer:                # consumers only
      group-id: <name>                   # fixed = compose service name (docs/events.md#topics)
      auto-offset-reset: earliest        # consumer rule 3
      key-deserializer: org.apache.kafka.common.serialization.StringDeserializer
      value-deserializer: org.apache.kafka.common.serialization.StringDeserializer
    producer:                # producers only
      key-serializer: org.apache.kafka.common.serialization.StringSerializer
      value-serializer: org.apache.kafka.common.serialization.StringSerializer
      acks: all
  # --- with mail (notification); docs name the vars SPRING_MAIL_HOST / SPRING_MAIL_PORT
  mail:
    host: ${SPRING_MAIL_HOST:mailhog}
    port: ${SPRING_MAIL_PORT:1025}

management:
  endpoints:
    web:
      exposure:
        include: health

# Service-specific settings: bind shared vars from architecture.md the same way.
# Suggested (not yet a documented convention), e.g.
# roomflow:
#   checkin-window: ${CHECKIN_WINDOW:PT15M}
```

Suggestion, not yet a documented convention: read service-specific values into a `@ConfigurationProperties` record under a `roomflow.*` prefix (e.g. `Duration checkinWindow`) rather than `@Value` strings scattered in code. If the team adopts it, record it in `docs/architecture.md#cross-cutting-conventions`.

`src/main/resources/db/migration/V1__baseline.sql`:

```sql
-- Baseline: the schema starts empty. Add tables in V2__..., V3__..., never edit an applied migration.
```

## Tests

`src/test/java/it/lap/roomflow/<svc>/TestcontainersConfiguration.java` — keep only the containers the service uses:

```java
package it.lap.roomflow.<svc>;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Real PostgreSQL and Kafka for integration tests, same images as docker-compose.yml.
 * {@link ServiceConnection} points the datasource, Flyway and Kafka at these containers.
 */
@TestConfiguration(proxyBeanMethods = false)
class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgresContainer() {
        return new PostgreSQLContainer("<postgres-image>");   // same tag as docker-compose.yml
    }

    @Bean
    @ServiceConnection
    KafkaContainer kafkaContainer() {
        return new KafkaContainer("<kafka-image>");           // same tag as docker-compose.yml
    }
}
```

`<Svc>ApplicationTests.java`:

```java
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class <Svc>ApplicationTests {

    @Test
    void contextLoads() {
    }
}
```

A service whose test needs neither Postgres nor Kafka (gateway) has no `TestcontainersConfiguration`; see `gateway/src/test` for a stub-server test instead.

## CLAUDE.md

```markdown
# <name>

<One line: what it owns, what it consumes/produces.> Work package: [`docs/services/<svc>.md`](../docs/services/<svc>.md).

- Build and test: `./mvnw verify` (needs Docker: tests use Testcontainers <PostgreSQL + Kafka>)
- Run in the stack: `docker compose up --build -d <name>` from the repo root
- Logs: `docker compose logs -f <name>`
- <Through the gateway: `curl localhost:8000/api/...`, OpenAPI at `localhost:8000/api/docs/<svc>` — or "No gateway route.">

Config comes only from env vars, all visible as `${VAR:default}` in `src/main/resources/application.yaml`; new ones also go into `docker-compose.yml` and `.env.example`.<With a database: Schema changes are new Flyway migrations in `src/main/resources/db/migration/`.>
```

## docker-compose entry and .env.example

Add under the Spring services section; the DB next to the other databases, its volume under `volumes:`.

```yaml
  <svc>-db:
    image: <postgres-image>
    environment:
      POSTGRES_DB: <svc>
      POSTGRES_USER: <svc>
      POSTGRES_PASSWORD: ${<SVC>_DB_PASSWORD:-<svc>}
    volumes:
      - <svc>-db-data:/var/lib/postgresql
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U <svc> -d <svc>"]
      interval: 5s
      timeout: 5s
      retries: 10
    restart: unless-stopped

  <name>:
    build: ./<svc>
    environment:
      DB_URL: jdbc:postgresql://<svc>-db:5432/<svc>
      DB_USER: <svc>
      DB_PASSWORD: ${<SVC>_DB_PASSWORD:-<svc>}
      KAFKA_BOOTSTRAP_SERVERS: ${KAFKA_BOOTSTRAP_SERVERS:-broker:9092}
      # plus every shared var the service reads, e.g. CAMPUS_TIMEZONE: ${CAMPUS_TIMEZONE:-Europe/Berlin}
    depends_on:
      <svc>-db:
        condition: service_healthy
      broker:
        condition: service_healthy
      kafka-init:
        condition: service_completed_successfully
    restart: unless-stopped
```

Rules: no `ports:` (only dashboard, gateway, kafka-ui and the extension UIs get host ports); every variable `${VAR:-default}` so a clone runs without `.env`; the healthcheck comes from the Dockerfile, so don't repeat it here. If the gateway must route to the service, add its `depends_on` and the route in `gateway/src/main/resources/application.yaml` per `docs/api.md#paths` (a contract change if the path is new).

`.env.example`: add `<SVC>_DB_PASSWORD=<svc>` under "Database credentials (test values)" and any new knob with a one-line comment.

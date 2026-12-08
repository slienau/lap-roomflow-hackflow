---
status: accepted
---

# Spring Boot for every service

All Java services (catalog, booking, analytics, simulator, notification, gateway) use Spring Boot with Maven and the same Java LTS version, pinned in Phase 0. The team is strongest in it, and Spring Kafka ships retry and dead-letter handling, Spring Cloud Gateway covers routing and JWT validation, and springdoc generates OpenAPI. One stack means shared conventions, shared Claude Code skills, and anyone can review anyone's PR. The spec allows mixing languages; we deliberately do not.

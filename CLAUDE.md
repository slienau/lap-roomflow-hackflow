# RoomFlow

Hackathon project: a Spring Boot + Kafka microservice system for booking campus rooms and comparing bookings with sensor occupancy. Five people build it in parallel, each with their own Claude Code session. The assignment is `docs/RoomFlow — Hackathon System Specification (LAP).pdf`; the team's binding interpretation is in `docs/`.

## Architecture invariants

- Each entity has one owner service, and each service talks only to its own database.
- Services communicate only through Kafka events. The gateway is the single synchronous entry point for the dashboard and API clients.
- Consumers are idempotent (`processed_event` table, same transaction), keyed by `roomId`, durable (fixed consumer group), and dead-letter after 3 attempts.
- All configuration comes from environment variables; times are UTC instants; IDs are UUIDs.
- Every service runs as exactly one instance.

## Stack

Java 21, Spring Boot 4, Maven; one standalone Maven project per service, base package `it.lap.roomflow.<service>`. Spring Boot 4 changed many APIs (Jackson 3, Spring Kafka 4, starter names): check Boot, Spring Kafka and Spring Cloud Gateway through Context7 before writing code against them. Integration tests use Testcontainers, never H2 or embedded Kafka.

## Where to look

- What to work on → the GitHub issue; it links to its work-package section and lists the acceptance criteria it closes. If issue and docs disagree, the docs win.
- Implementing anything in a service → its work package in `docs/services/<service>.md` (scope, API, rules, acceptance criteria).
- Producing or consuming events → `docs/events.md` and the examples in `contracts/events/`.
- Adding or changing an endpoint or error response → `docs/api.md`.
- Containers, ports, flows, shared env vars → `docs/architecture.md`.
- Domain terms (booking, no-show, utilisation, …) → `GLOSSARY.md`; use its terms in code and docs.
- Why something is done a certain way → `docs/adr/`.
- Coding conventions (packages, injection, time, logging, tests, style) → `docs/guidelines.md`.
- Branches, commits, PRs, reviews and the definition of done → `CONTRIBUTING.md` and `docs/code-review.md`.

## Contract changes

`docs/events.md`, `contracts/`, `docs/api.md`, and the shape of public endpoints are shared contracts between five people. When a task seems to need a change there, stop and tell the user; the change goes into its own PR reviewed by every affected owner.

## Keeping docs true

When behaviour is decided or changed during a task, update the doc that describes it in the same change.

The `README.md` is one of those docs: it is what the graders read first. A change to something it states (containers and URLs, who publishes and consumes which topic, the demo steps, an interpretation of the spec, how the system is verified) updates the README in the same PR.

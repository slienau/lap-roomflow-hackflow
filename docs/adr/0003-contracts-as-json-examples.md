---
status: accepted
---

# Event contracts are JSON examples, not a shared library

Each service defines its own event DTOs. The shared contract is `docs/events.md` plus one example payload per event type in `contracts/events/`, and every consumer has a test that deserializes those examples. A shared Maven module would couple the services' release cycles, break the "each folder is its own Docker build context" layout the spec asks for, and hide contract changes inside a version bump. The cost is some duplicated DTO code, which Claude Code writes in minutes.

## Consequences

Changing a contract means one PR that updates `docs/events.md` and `contracts/events/`, reviewed by the owner of every consumer. Consumer tests read the examples from `../contracts/events/` relative to the service folder, so they run locally and in CI; Docker image builds skip tests because the build context is the service folder only.

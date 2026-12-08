---
status: accepted
---

# Events travel as JSON strings without type headers

Kafka keys and values are plain strings: the key is the `roomId`, the value is the event's JSON text. Producers use `StringSerializer`; consumers use `StringDeserializer` and parse the JSON into their own DTOs. Spring Kafka's JSON serializer adds a `__TypeId__` header naming the producer's Java class, which would couple services that deliberately share no classes ([ADR 0003](./0003-contracts-as-json-examples.md)). Plain strings also fit the [outbox](./0004-transactional-outbox.md): the outbox row already stores the JSON text, and the relay sends it unchanged.

## Consequences

Parsing happens inside the listener, so invalid JSON surfaces as a listener exception. That exception type is registered as not retryable on the `DefaultErrorHandler`, so invalid JSON still goes straight to the DLT after one attempt ([`events.md`](../events.md#consumer-rules), rule 4).

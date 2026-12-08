---
status: accepted
---

# Kafka in KRaft mode as the message broker

We use a single Kafka broker in KRaft mode (no ZooKeeper). The spec's messaging requirements map directly onto Kafka features: per-room ordering is the message key, catch-up after downtime is a consumer group with committed offsets, and replaying a topic from the beginning rebuilds a replica. RabbitMQ and ActiveMQ Artemis were considered; both need extra work for ordering and replay.

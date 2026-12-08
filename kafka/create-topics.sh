#!/usr/bin/env bash
# Creates every RoomFlow topic and its dead-letter topic (docs/events.md#topics).
# Run once by the kafka-init container before any service starts.
# Idempotent: --if-not-exists makes repeated runs a no-op.
set -euo pipefail

BOOTSTRAP="${KAFKA_BOOTSTRAP_SERVERS:?KAFKA_BOOTSTRAP_SERVERS must be set}"
TOPICS_CLI=/opt/kafka/bin/kafka-topics.sh

for topic in catalog.rooms bookings.events sensors.occupancy; do
  # A .DLT topic needs the same partition count as its source topic,
  # because the dead-letter recoverer publishes to the same partition number.
  for name in "$topic" "$topic.DLT"; do
    "$TOPICS_CLI" --bootstrap-server "$BOOTSTRAP" --create --if-not-exists \
      --topic "$name" --partitions 3 --replication-factor 1
  done
done

echo "Topics:"
"$TOPICS_CLI" --bootstrap-server "$BOOTSTRAP" --list

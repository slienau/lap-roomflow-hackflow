#!/usr/bin/env bash
# Checks every example in contracts/events/ against the envelope in docs/events.md#envelope:
# valid JSON object, eventId a UUID, eventType a known type matching the file name, timestamp a UTC instant.
# Usage: scripts/check-event-contracts.sh [dir]   (runs in CI before ./mvnw verify)
set -euo pipefail

dir="${1:-contracts/events}"
known_types='ROOM_CREATED ROOM_UPDATED ROOM_DELETED BOOKING_CREATED BOOKING_UPDATED BOOKING_CANCELLED BOOKING_CHECKED_IN BOOKING_NO_SHOW SENSOR_READING'
failed=0
count=0

for file in "$dir"/*.json; do
  [ -e "$file" ] || { echo "No JSON files in $dir"; exit 1; }
  count=$((count + 1))
  # room-created.json -> ROOM_CREATED
  expected_type=$(basename "$file" .json | tr 'a-z-' 'A-Z_')
  errors=$(jq -r --arg expected "$expected_type" --arg known "$known_types" '
    if type != "object" then "not a JSON object"
    else
      (if (.eventId | type) == "string"
            and (.eventId | test("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$"))
         then empty else "eventId missing or not a lowercase UUID" end),
      (if (.eventType | type) == "string" and ((.eventType) as $t | $known | split(" ") | index($t))
         then empty else "eventType missing or not a type from docs/events.md" end),
      (if .eventType == $expected then empty else "eventType does not match file name (expected \($expected))" end),
      (if (.timestamp | type) == "string"
            and (.timestamp | test("^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]+)?Z$"))
         then empty else "timestamp missing or not an ISO-8601 UTC instant" end)
    end' "$file" 2>&1) || errors="invalid JSON: $errors"
  if [ -n "$errors" ]; then
    failed=1
    while IFS= read -r line; do echo "::error file=$file::$line"; done <<< "$errors"
  fi
done

if [ "$failed" -ne 0 ]; then
  echo "Event contract check failed."
  exit 1
fi
echo "All $count event contracts have a valid envelope."

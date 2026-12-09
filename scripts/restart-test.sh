#!/usr/bin/env bash
# Deployment checks for docs/services/infrastructure.md#acceptance-criteria (issue #5):
#   1. clean start: `down -v`, then `up --build`, everything healthy, no manual step (repeated)
#   2. all six topics exist with 3 partitions
#   3. stopping and starting any single service loses no events: events are created while it is
#      down, and afterwards every consumer group is back at lag 0 and no dead-letter topic grew
#   4. booking-service only: an [attend] booking whose check-in window ends while booking-service is
#      down still ends CHECKED_IN (docs/services/booking.md#acceptance-criteria). Needs the running
#      booking-service to have a CHECKIN_WINDOW of at most 2 minutes written as PTnM or PTnS (e.g. PT1M);
#      otherwise a SKIP (a FAIL with --strict). At M2: CHECKIN_WINDOW=PT1M scripts/restart-test.sh --strict
#
# Usage: scripts/restart-test.sh [--strict] [--fresh-images] [--rounds N] [--skip-clean-start] [service ...]
#   --strict            for M2 and the hand-in: a missing consumer group, failed test traffic or a
#                       local .env / uncommitted change is a FAIL instead of a SKIP or warning
#   --fresh-images      remove the images first and build without cache ("a machine without any images")
#   --rounds N          how many times to repeat the clean start (default 2)
#   --skip-clean-start  test restarts against the stack that is already running
#   service ...         services to restart (default: every long-running service in docker-compose.yml)
# Env: DOWNTIME (s a service stays stopped, default 15), WAIT_TIMEOUT (s to become healthy, default 300),
#      LAG_TIMEOUT (s for a consumer group to reach lag 0, default 120), GATEWAY (default http://localhost:8000),
#      CHECKIN_WINDOW (passed to docker compose on a clean start; PT1M enables check 4),
#      KEYCLOAK (default http://localhost:8180; writes carry a demo-admin token when it answers).
# Needs docker compose, curl and jq. Destructive: `down -v` deletes all RoomFlow volumes. Run from the repo root.
set -euo pipefail
# Git Bash on Windows rewrites absolute paths like /opt/kafka/bin/... into C:/Program Files/Git/opt/...
# before they reach `docker compose exec`; this turns that off (no effect elsewhere).
export MSYS_NO_PATHCONV=1

DOWNTIME="${DOWNTIME:-15}"
WAIT_TIMEOUT="${WAIT_TIMEOUT:-300}"
LAG_TIMEOUT="${LAG_TIMEOUT:-120}"
GATEWAY="${GATEWAY:-http://localhost:8000}"
KEYCLOAK="${KEYCLOAK:-http://localhost:8180}"
KEYCLOAK="${KEYCLOAK%/}"
AUTH=()
ROUNDS=2
STRICT=false
FRESH_IMAGES=false
CLEAN_START=true
SERVICES=()

while [ $# -gt 0 ]; do
  case "$1" in
    --strict) STRICT=true ;;
    --fresh-images) FRESH_IMAGES=true ;;
    --rounds) ROUNDS="$2"; shift ;;
    --skip-clean-start) CLEAN_START=false ;;
    -h|--help) sed -n '2,23p' "$0"; exit 0 ;;
    -*) echo "Unknown option $1" >&2; exit 2 ;;
    *) SERVICES+=("$1") ;;
  esac
  shift
done

for tool in docker curl jq; do
  command -v "$tool" > /dev/null || { echo "$tool is required" >&2; exit 2; }
done

TOPICS=(catalog.rooms bookings.events sensors.occupancy catalog.rooms.DLT bookings.events.DLT sensors.occupancy.DLT)
DLT_TOPICS=(catalog.rooms.DLT bookings.events.DLT sensors.occupancy.DLT)
# Fixed consumer groups and the topics they read (docs/events.md#topics); notification joins with the extensions.
CONSUMER_GROUPS=(booking-service analytics-service sensor-simulator notification-service)
consumed_topics() {
  case "$1" in
    booking-service) echo "catalog.rooms sensors.occupancy" ;;
    analytics-service) echo "catalog.rooms bookings.events sensors.occupancy" ;;
    sensor-simulator) echo "catalog.rooms bookings.events" ;;
    notification-service) echo "catalog.rooms bookings.events" ;;
  esac
}
ONE_SHOT=(kafka-init)

failures=0
skips=0
pass() { echo "  PASS  $*"; }
fail() { echo "  FAIL  $*"; failures=$((failures + 1)); }
skip() { echo "  SKIP  $*"; skips=$((skips + 1)); }
# A gap that is expected before M2: SKIP normally, FAIL with --strict.
gap() { if $STRICT; then fail "$*"; else skip "$*"; fi; }
section() { echo; echo "== $* =="; }

kafka() { docker compose exec -T broker "/opt/kafka/bin/$1" "${@:2}"; }

long_running_services() {
  local service
  for service in $(docker compose config --services); do
    [[ " ${ONE_SHOT[*]} " == *" $service "* ]] || echo "$service"
  done
}

# Prints healthy | running | starting | unhealthy | exited | missing for one service.
service_state() {
  local id
  id=$(docker compose ps -q "$1" 2>/dev/null | head -1)
  [ -n "$id" ] || { echo missing; return; }
  docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id"
}

# Waits until every given service is healthy (or running, if it has no healthcheck).
wait_healthy() {
  local deadline=$((SECONDS + WAIT_TIMEOUT)) pending service state
  while :; do
    pending=()
    for service in "$@"; do
      state=$(service_state "$service")
      [[ "$state" == healthy || "$state" == running ]] || pending+=("$service=$state")
    done
    [ ${#pending[@]} -eq 0 ] && return 0
    if [ $SECONDS -ge $deadline ]; then
      echo "  not healthy after ${WAIT_TIMEOUT}s: ${pending[*]}"
      return 1
    fi
    sleep 3
  done
}

# Sum of the end offsets of a topic's partitions, or "error".
end_offset() {
  local out
  out=$(kafka kafka-get-offsets.sh --bootstrap-server localhost:9092 --topic "$1" 2>/dev/null) || { echo error; return; }
  [ -n "$out" ] || { echo error; return; }
  awk -F: '{ sum += $3 } END { print sum + 0 }' <<< "$out"
}

# Total lag of a group, "missing" if Kafka says the group does not exist, "error" otherwise.
group_lag() {
  local out
  out=$(kafka kafka-consumer-groups.sh --bootstrap-server localhost:9092 --describe --group "$1" 2>&1) || true
  if grep -q 'CURRENT-OFFSET' <<< "$out"; then
    # Columns: GROUP TOPIC PARTITION CURRENT-OFFSET LOG-END-OFFSET LAG ...; "-" means nothing committed yet.
    awk '$1 == g { if ($6 == "-") { lag += $5 } else { lag += $6 } } END { print lag + 0 }' g="$1" <<< "$out"
  elif grep -qE 'GroupIdNotFoundException|does not exist' <<< "$out"; then
    echo missing
  else
    echo error   # e.g. COORDINATOR_LOAD_IN_PROGRESS right after a broker restart: retried
  fi
}

# Retries until lag 0 or LAG_TIMEOUT; prints the last result.
wait_lag_zero() {
  local group="$1" deadline=$((SECONDS + LAG_TIMEOUT)) lag
  while :; do
    lag=$(group_lag "$group")
    [[ "$lag" == missing || "$lag" == 0 ]] && { echo "$lag"; return; }
    [ $SECONDS -ge $deadline ] && { echo "$lag"; return; }
    sleep 3
  done
}

dlt_total() {
  local total=0 topic offset
  for topic in "${DLT_TOPICS[@]}"; do
    offset=$(end_offset "$topic")
    [ "$offset" == error ] && { echo error; return; }
    total=$((total + offset))
  done
  echo "$total"
}

check_topics() {
  section "Topics"
  local described topic partitions
  described=$(kafka kafka-topics.sh --bootstrap-server localhost:9092 --describe 2>/dev/null) || described=""
  for topic in "${TOPICS[@]}"; do
    partitions=$(awk -v t="$topic" '$1 == "Topic:" && $2 == t { for (i = 1; i <= NF; i++) if ($i == "PartitionCount:") print $(i + 1) }' <<< "$described")
    if [ "$partitions" == 3 ]; then pass "$topic has 3 partitions"; else fail "$topic: partitions=${partitions:-missing}"; fi
  done
}

check_groups() {
  local group lag
  for group in "${CONSUMER_GROUPS[@]}"; do
    lag=$(wait_lag_zero "$group")
    case "$lag" in
      0) pass "consumer group $group at lag 0" ;;
      missing) gap "consumer group $group does not exist (not consuming yet, or a wrong group id)" ;;
      error) fail "consumer group $group could not be read within ${LAG_TIMEOUT}s" ;;
      *) fail "consumer group $group still has lag $lag after ${LAG_TIMEOUT}s" ;;
    esac
  done
}

# --- Test traffic while a service is down ---------------------------------------

uuid() { docker compose exec -T broker cat /proc/sys/kernel/random/uuid | tr -d '\r\n'; }

# ISO instant N hours from now (GNU date, then BSD date for macOS).
hours_from_now() {
  date -u -d "+$1 hours" +%Y-%m-%dT%H:00:00Z 2>/dev/null || date -u -v+"$1"H +%Y-%m-%dT%H:00:00Z
}

# jq output without the \r a native jq.exe adds under Git Bash on Windows.
jqr() { jq -r "$@" | tr -d '\r'; }

# A SENSOR_READING for a room nobody knows: consumers must tolerate unknown references (events.md rule 6).
publish_reading() {
  local room event
  room=$(uuid)
  event=$(jq -cn --arg id "$(uuid)" --arg room "$room" --arg ts "$(date -u +%Y-%m-%dT%H:%M:%SZ)" \
    '{eventId: $id, eventType: "SENSOR_READING", timestamp: $ts, roomId: $room, peopleCount: 0}' | tr -d '\r')
  printf '%s|%s\n' "$room" "$event" \
    | kafka kafka-console-producer.sh --bootstrap-server localhost:9092 --topic sensors.occupancy \
        --reader-property parse.key=true --reader-property key.separator='|' > /dev/null 2>&1
}

# Authorization header for writes through the gateway: a token of demo-admin (role admin) when Keycloak
# answers (docs/services/keycloak.md), so the traffic also gets through with AUTH_ENABLED=true. Nothing when it
# doesn't; with AUTH_ENABLED=false the gateway needs none. Fills the AUTH array.
auth_header() {
  local token
  token=$(curl -fsS --max-time 10 "$KEYCLOAK/realms/roomflow/protocol/openid-connect/token" \
    -d grant_type=password -d client_id=roomflow-cli -d username=demo-admin \
    --data-urlencode "password=${KEYCLOAK_DEMO_ADMIN_PASSWORD:-admin}" 2>/dev/null \
    | jqr '.access_token // empty' 2>/dev/null) || token=""
  AUTH=()
  if [ -n "$token" ]; then
    AUTH=(-H "Authorization: Bearer $token")
  fi
}

# Creates a room with a unique name (names are unique per building) through the gateway.
create_room() {
  local building
  building=$(curl -fsS --max-time 10 "$GATEWAY/api/buildings" 2>/dev/null | jqr '.[0].id // empty' 2>/dev/null) || return 0
  [ -n "$building" ] || return 0
  auth_header
  curl -fsS --max-time 10 -X POST "$GATEWAY/api/rooms" -H 'Content-Type: application/json' ${AUTH[@]+"${AUTH[@]}"} \
    -d "$(jq -cn --arg b "$building" --arg n "restart-test-$(uuid)" \
      '{buildingId: $b, name: $n, capacity: 10, type: "MEETING", equipment: []}')" > /dev/null 2>&1 || true
}

# Books a room that existed before the service was stopped, so booking-service already has it in its
# replica (a room created a moment ago may not have reached the replica yet: UNKNOWN_ROOM). The
# script's own restart-test rooms are skipped whatever order the list comes in, and one attendee fits
# any room (no CAPACITY_EXCEEDED). Retries with another hour on a conflict with an existing booking.
create_booking() {
  local room hours
  room=$(curl -fsS --max-time 10 "$GATEWAY/api/rooms" 2>/dev/null \
    | jqr 'map(select(.name | startswith("restart-test-") | not)) | .[0].id // empty' 2>/dev/null) || return 0
  [ -n "$room" ] || return 0
  auth_header
  for _ in 1 2 3 4 5; do
    hours=$((24 + RANDOM % 400))
    if curl -fsS --max-time 10 -X POST "$GATEWAY/api/bookings" -H 'Content-Type: application/json' ${AUTH[@]+"${AUTH[@]}"} \
        -d "$(jq -cn --arg r "$room" --arg s "$(hours_from_now "$hours")" --arg e "$(hours_from_now $((hours + 1)))" \
          '{roomId: $r, organizer: "restart.test@campus.example", title: "restart-test", start: $s, end: $e, expectedAttendees: 1}')" \
        > /dev/null 2>&1; then
      return 0
    fi
    sleep 2
  done
}

# Produces events on every topic the stopped service consumes. Failures only show up later as
# "got no new events", so they never abort the run.
generate_traffic() {
  local topics
  topics=$(consumed_topics "$1")
  [ -n "$topics" ] || return 0
  if [[ " $topics " == *" sensors.occupancy "* ]]; then publish_reading || true; fi
  if [[ " $topics " == *" catalog.rooms "* ]]; then create_room; fi
  if [[ " $topics " == *" bookings.events "* ]]; then create_booking; fi
}

# --- Check-in across a booking-service restart (check 4) -----------------------

# ISO instant N seconds from now, to the second (GNU date, then BSD date for macOS).
seconds_from_now() {
  date -u -d "+$1 seconds" +%Y-%m-%dT%H:%M:%SZ 2>/dev/null || date -u -v+"$1"S +%Y-%m-%dT%H:%M:%SZ
}

# CHECKIN_WINDOW of the running booking-service container, in seconds; empty if it is not a plain PTnM/PTnS.
# Read from the container, not from `docker compose config`: with --skip-clean-start, `docker compose start`
# brings back the container with the environment it was created with, whatever the shell says now.
checkin_window_seconds() {
  local id window
  id=$(docker compose ps -q booking-service 2>/dev/null | head -1)
  [ -n "$id" ] || return 0
  window=$(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$id" 2>/dev/null \
    | tr -d '\r' | sed -n 's/^CHECKIN_WINDOW=//p' | head -1) || return 0
  if [[ "$window" =~ ^PT([0-9]+)M$ ]]; then echo $(( BASH_REMATCH[1] * 60 ))
  elif [[ "$window" =~ ^PT([0-9]+)S$ ]]; then echo "${BASH_REMATCH[1]}"
  fi
}

CHECKIN_BOOKING=""
CHECKIN_WINDOW_END=0

# Books an [attend] booking (the simulator always reports people in it, simulator.md rule 4) that starts
# BOOKING_LEAD seconds from now, so its check-in window ends while booking-service is down. Sets
# CHECKIN_BOOKING and CHECKIN_WINDOW_END (epoch seconds); leaves CHECKIN_BOOKING empty if that is not possible.
BOOKING_LEAD=25
prepare_checkin_booking() {
  CHECKIN_BOOKING=""
  local window rooms room response
  window=$(checkin_window_seconds)
  if [ -z "$window" ] || [ "$window" -gt 120 ]; then
    gap "check-in across the restart not tested: booking-service needs CHECKIN_WINDOW=PT1M (a clean start with CHECKIN_WINDOW=PT1M in the shell); its window is ${window:-not PTnM/PTnS} s"
    return
  fi
  rooms=$(curl -fsS --max-time 10 "$GATEWAY/api/rooms" 2>/dev/null \
    | jqr 'map(select(.name | startswith("restart-test-") | not)) | .[].id' 2>/dev/null) || rooms=""
  auth_header
  for room in $rooms; do
    response=$(curl -fsS --max-time 10 -X POST "$GATEWAY/api/bookings" -H 'Content-Type: application/json' ${AUTH[@]+"${AUTH[@]}"} \
      -d "$(jq -cn --arg r "$room" --arg s "$(seconds_from_now "$BOOKING_LEAD")" --arg e "$(seconds_from_now 900)" \
        '{roomId: $r, organizer: "restart.test@campus.example", title: "restart-test [attend]", start: $s, end: $e, expectedAttendees: 1}')" \
      2>/dev/null) || continue   # e.g. BOOKING_OVERLAP in this room: try the next one
    CHECKIN_BOOKING=$(jqr '.id // empty' <<< "$response" 2>/dev/null) || CHECKIN_BOOKING=""
    CHECKIN_WINDOW_END=$(( $(date -u +%s) + BOOKING_LEAD + window ))
    [ -n "$CHECKIN_BOOKING" ] && break
  done
  if [ -z "$CHECKIN_BOOKING" ]; then
    gap "check-in across the restart not tested: could not create a booking through the gateway"
    return
  fi
  echo "  booked $CHECKIN_BOOKING ([attend]); its check-in window ends in $((CHECKIN_WINDOW_END - $(date -u +%s)))s"
  # Let the outbox relay publish BOOKING_CREATED so the simulator knows the booking before booking stops.
  sleep 5
}

# After the restart: the booking must end CHECKED_IN (not NO_SHOW) within LAG_TIMEOUT.
verify_checkin_booking() {
  [ -n "$CHECKIN_BOOKING" ] || return 0
  local deadline=$((SECONDS + LAG_TIMEOUT)) status=""
  while [ $SECONDS -lt $deadline ]; do
    status=$(curl -fsS --max-time 10 "$GATEWAY/api/bookings/$CHECKIN_BOOKING" 2>/dev/null | jqr '.status // empty' 2>/dev/null) || status=""
    [[ "$status" == CHECKED_IN || "$status" == NO_SHOW ]] && break
    sleep 3
  done
  case "$status" in
    CHECKED_IN) pass "[attend] booking whose window ended during the restart is CHECKED_IN" ;;
    NO_SHOW) fail "[attend] booking whose window ended during the restart turned NO_SHOW" ;;
    *) gap "[attend] booking is still ${status:-unreadable} after ${LAG_TIMEOUT}s (check-in not implemented yet?)" ;;
  esac
}

# --- Phases ---------------------------------------------------------------------

check_fresh_checkout() {
  local problems=()
  [ -e .env ] && problems+=(".env exists, so the compose defaults a fresh clone uses are not tested")
  [ -z "$(git status --porcelain 2>/dev/null)" ] || problems+=("uncommitted changes are part of the build")
  local p
  for p in ${problems[@]+"${problems[@]}"}; do
    if $STRICT; then fail "$p"; else echo "  warn  $p"; fi
  done
}

clean_start() {
  local round="$1"
  section "Clean start, round $round of $ROUNDS"
  if $FRESH_IMAGES && [ "$round" == 1 ]; then
    docker compose down -v --remove-orphans --rmi all
    # --rmi keeps the BuildKit cache; rebuild every layer like a machine that never built the images.
    docker compose build --no-cache --pull || { fail "docker compose build --no-cache failed"; return; }
  else
    docker compose down -v --remove-orphans
  fi
  if ! docker compose up --build -d; then
    fail "docker compose up --build failed"
    return
  fi
  # shellcheck disable=SC2046 # one argument per service name
  if wait_healthy $(long_running_services); then
    pass "all services healthy after a clean start"
  else
    fail "clean start round $round"
    docker compose ps
  fi
  if [ "$(docker inspect -f '{{.State.ExitCode}}' "$(docker compose ps -aq kafka-init)")" == 0 ]; then
    pass "kafka-init exited 0"
  else
    fail "kafka-init did not exit 0"
  fi
}

restart_one() {
  local service="$1" dlt_before dlt_after topics topic
  local -a before=()
  section "Restart $service"
  dlt_before=$(dlt_total)
  topics=$(consumed_topics "$service")
  for topic in $topics; do before+=("$(end_offset "$topic")"); done

  local downtime="$DOWNTIME"
  if [ "$service" == booking-service ]; then
    prepare_checkin_booking
    # Stay down until the booking's check-in window has ended, plus a margin.
    if [ -n "$CHECKIN_BOOKING" ]; then
      local until_end=$(( CHECKIN_WINDOW_END - $(date -u +%s) + 10 ))
      [ "$until_end" -gt "$downtime" ] && downtime="$until_end"
    fi
  fi

  docker compose stop "$service" > /dev/null
  echo "  stopped; creating events it consumes, then waiting ${downtime}s"
  generate_traffic "$service"
  sleep "$downtime"
  docker compose start "$service" > /dev/null

  # shellcheck disable=SC2046 # one argument per service name
  if wait_healthy $(long_running_services); then
    pass "$service and everything else healthy again"
  else
    fail "$service: stack not healthy after restart"
    return
  fi

  local i=0 after
  for topic in $topics; do
    after=$(end_offset "$topic")
    if [[ "$after" != error && "${before[$i]}" != error && "$after" -gt "${before[$i]}" ]]; then
      pass "$topic got new events while $service was down"
    else
      gap "$topic got no new events while $service was down (endpoint missing? check the gateway)"
    fi
    i=$((i + 1))
  done

  [ "$service" == booking-service ] && verify_checkin_booking
  check_groups
  dlt_after=$(dlt_total)
  if [[ "$dlt_before" == error || "$dlt_after" == error ]]; then
    fail "could not read the dead-letter topics"
  elif [ "$dlt_after" == "$dlt_before" ]; then
    pass "no new dead letters"
  else
    fail "dead-letter topics grew from $dlt_before to $dlt_after records"
  fi
}

cd "$(dirname "$0")/.."

section "Checkout"
check_fresh_checkout

if $CLEAN_START; then
  for round in $(seq 1 "$ROUNDS"); do clean_start "$round"; done
else
  section "Using the running stack"
  # shellcheck disable=SC2046 # one argument per service name
  if wait_healthy $(long_running_services); then pass "all services healthy"; else fail "stack not healthy"; fi
fi

check_topics
section "Consumer groups before restarts"
check_groups

if [ ${#SERVICES[@]} -eq 0 ]; then
  while IFS= read -r service; do SERVICES+=("$service"); done < <(long_running_services)
fi
for service in "${SERVICES[@]}"; do restart_one "$service"; done

section "Result"
echo "  $failures failed, $skips skipped"
$STRICT || [ "$skips" -eq 0 ] || echo "  Skips are expected before M2; run with --strict at M2 and before the hand-in."
[ "$failures" -eq 0 ]

#!/usr/bin/env bash
# Deployment checks for docs/services/infrastructure.md#acceptance-criteria (issue #5):
#   1. clean start: `down -v`, then `up --build`, everything healthy, no manual step (repeated)
#   2. all six topics exist with 3 partitions
#   3. stopping and starting any single service loses no events: afterwards every consumer group
#      is back at lag 0 and no dead-letter topic grew
#
# Usage: scripts/restart-test.sh [--fresh-images] [--rounds N] [--skip-clean-start] [service ...]
#   --fresh-images      also remove the images first (closest to "a machine without any images")
#   --rounds N          how many times to repeat the clean start (default 2)
#   --skip-clean-start  test restarts against the stack that is already running
#   service ...         services to restart (default: every long-running service in docker-compose.yml)
# Env: DOWNTIME (seconds a service stays stopped, default 15), WAIT_TIMEOUT (seconds, default 300).
#
# Destructive: `down -v` deletes all RoomFlow volumes (databases, Kafka data). Run from the repo root.
set -euo pipefail

DOWNTIME="${DOWNTIME:-15}"
WAIT_TIMEOUT="${WAIT_TIMEOUT:-300}"
ROUNDS=2
FRESH_IMAGES=false
CLEAN_START=true
SERVICES=()

while [ $# -gt 0 ]; do
  case "$1" in
    --fresh-images) FRESH_IMAGES=true ;;
    --rounds) ROUNDS="$2"; shift ;;
    --skip-clean-start) CLEAN_START=false ;;
    -h|--help) sed -n '2,16p' "$0"; exit 0 ;;
    -*) echo "Unknown option $1" >&2; exit 2 ;;
    *) SERVICES+=("$1") ;;
  esac
  shift
done

TOPICS=(catalog.rooms bookings.events sensors.occupancy catalog.rooms.DLT bookings.events.DLT sensors.occupancy.DLT)
DLT_TOPICS=(catalog.rooms.DLT bookings.events.DLT sensors.occupancy.DLT)
# Fixed consumer groups (docs/events.md#topics); notification-service joins with the extensions.
CONSUMER_GROUPS=(booking-service analytics-service sensor-simulator)
ONE_SHOT=(kafka-init)

failures=0
skips=0
pass() { echo "  PASS  $*"; }
fail() { echo "  FAIL  $*"; failures=$((failures + 1)); }
skip() { echo "  SKIP  $*"; skips=$((skips + 1)); }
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

# Sum of the end offsets of a topic's partitions.
end_offset() {
  kafka kafka-get-offsets.sh --bootstrap-server localhost:9092 --topic "$1" 2>/dev/null \
    | awk -F: '{ sum += $3 } END { print sum + 0 }'
}

# Total lag of a group; "missing" if the group has never committed (e.g. still the walking skeleton).
group_lag() {
  local out
  out=$(kafka kafka-consumer-groups.sh --bootstrap-server localhost:9092 --describe --group "$1" 2>&1) || true
  if ! grep -q 'CURRENT-OFFSET' <<< "$out"; then echo missing; return; fi
  # Columns: GROUP TOPIC PARTITION CURRENT-OFFSET LOG-END-OFFSET LAG ...; "-" means nothing committed yet.
  awk '$1 == g { if ($6 == "-") { lag += $5 } else { lag += $6 } } END { print lag + 0 }' g="$1" <<< "$out"
}

wait_lag_zero() {
  local group="$1" deadline=$((SECONDS + 120)) lag
  while :; do
    lag=$(group_lag "$group")
    [[ "$lag" == missing || "$lag" == 0 ]] && { echo "$lag"; return; }
    [ $SECONDS -ge $deadline ] && { echo "$lag"; return; }
    sleep 3
  done
}

dlt_total() {
  local total=0 topic
  for topic in "${DLT_TOPICS[@]}"; do total=$((total + $(end_offset "$topic"))); done
  echo "$total"
}

check_topics() {
  section "Topics"
  local described topic partitions
  described=$(kafka kafka-topics.sh --bootstrap-server localhost:9092 --describe 2>/dev/null)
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
      missing) skip "consumer group $group does not exist yet (service still the walking skeleton?)" ;;
      *) fail "consumer group $group still has lag $lag" ;;
    esac
  done
}

clean_start() {
  local round="$1"
  section "Clean start, round $round of $ROUNDS"
  if $FRESH_IMAGES && [ "$round" == 1 ]; then
    docker compose down -v --remove-orphans --rmi all
  else
    docker compose down -v --remove-orphans
  fi
  if ! docker compose up --build -d; then
    fail "docker compose up --build failed"
    return
  fi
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
  local service="$1" dlt_before dlt_after readings_before readings_after
  section "Restart $service"
  dlt_before=$(dlt_total)
  readings_before=$(end_offset sensors.occupancy)
  docker compose stop "$service" > /dev/null
  echo "  stopped, waiting ${DOWNTIME}s"
  sleep "$DOWNTIME"
  docker compose start "$service" > /dev/null
  if wait_healthy $(long_running_services); then
    pass "$service and everything else healthy again"
  else
    fail "$service: stack not healthy after restart"
    return
  fi
  readings_after=$(end_offset sensors.occupancy)
  if [ "$readings_after" -le "$readings_before" ] && [ "$service" != sensor-simulator ]; then
    echo "  note: no readings were published meanwhile; with seeded rooms the simulator provides traffic"
  fi
  check_groups
  dlt_after=$(dlt_total)
  if [ "$dlt_after" == "$dlt_before" ]; then
    pass "no new dead letters"
  else
    fail "dead-letter topics grew from $dlt_before to $dlt_after records"
  fi
}

cd "$(dirname "$0")/.."

if $CLEAN_START; then
  for round in $(seq 1 "$ROUNDS"); do clean_start "$round"; done
else
  section "Using the running stack"
  wait_healthy $(long_running_services) && pass "all services healthy" || fail "stack not healthy"
fi

check_topics
section "Consumer groups before restarts"
check_groups

[ ${#SERVICES[@]} -gt 0 ] || mapfile -t SERVICES < <(long_running_services)
for service in "${SERVICES[@]}"; do restart_one "$service"; done

section "Result"
echo "  $failures failed, $skips skipped"
[ "$failures" -eq 0 ]

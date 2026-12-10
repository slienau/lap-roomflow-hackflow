#!/usr/bin/env bash
# Gives the dashboard a few minutes of real use today, on top of the seeded demo history
# (docs/services/dashboard.md#demo-warm-up). It books five
# [attend] bookings and one [no-show] booking in seed rooms, which the demo never deletes, the first ones
# 30 s from now, and waits until all of them have ended as CHECKED_IN or NO_SHOW: about 6 minutes.
#
# Run it after the last 'docker compose down -v' and before the demo:
#   CHECKIN_WINDOW=PT1M docker compose up --build -d --wait
#   demo/warmup.sh                the longest booking lasts 5 minutes
#   demo/warmup.sh --minutes N    N minutes instead (1-60): longer means more booked hours
# Env: GATEWAY, DASHBOARD and KEYCLOAK as for demo/demo.sh.
# Needs bash, curl, jq and docker compose (it checks that the services are healthy).
set -euo pipefail

MINUTES=5
while [ $# -gt 0 ]; do
  case "$1" in
    --minutes)
      [[ "${2:-}" =~ ^[0-9]+$ ]] && [ "$2" -ge 1 ] && [ "$2" -le 60 ] \
        || { echo "--minutes needs a whole number from 1 to 60" >&2; exit 2; }
      MINUTES=$2
      shift ;;
    -h|--help) sed -n '2,12p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "unknown option: $1 (see --help)" >&2; exit 2 ;;
  esac
  shift
done

for tool in curl jq docker; do
  command -v "$tool" > /dev/null || { echo "$tool is required" >&2; exit 2; }
done

# docker compose needs the repo root (compose file and project name).
cd "$(dirname "$0")/.."
# Helpers shared with demo/demo.sh: requests, the Keycloak token, bookings, service state.
# shellcheck source=demo/lib.sh
. demo/lib.sh

say() { echo "  $*"; }
ok() { echo "  OK    $*"; }
look() { echo "  LOOK  $*"; }
die() {
  echo "  FAIL  $*" >&2
  echo >&2
  echo "Warm-up stopped." >&2
  exit 1
}
# Time of an ISO instant as HH:MM:SS: the bookings last minutes, not hours.
clock() { sed -E 's/^.*T([0-9]{2}:[0-9]{2}:[0-9]{2}).*$/\1/' <<< "$1"; }

# The bookings as ROOM|TITLE|FROM|TO|ATTENDEES, FROM and TO in tenths of the warm-up's length after its
# start. ROOM is the code of a seed room; demo step 6 deletes only a room of its own Demo Hall, so these
# bookings stay in the no-show rate and the charts. [attend] and [no-show] in the title fix the outcome
# (docs/services/simulator.md#reading-rules-per-room-per-tick). A-202 has an attended booking and right
# after it a no-show, so one room is used only part of its booked time.
PLAN=(
  "A-101|Algorithms lecture [attend]|0|10|50"
  "B-101|Java lab session [attend]|0|8|24"
  "B-202|Project meeting [attend]|0|8|7"
  "A-203|Thesis seminar [attend]|0|7|11"
  "A-202|Office hours [attend]|0|4|4"
  "A-202|Study group [no-show]|4|10|5"
)
LEAD=30
TENTH=$((MINUTES * 6))

echo
echo "=== Warm-up: real bookings for the KPI tiles and the 7-day charts ==="
require_stack catalog-service booking-service analytics-service sensor-simulator gateway
ok "services healthy, gateway answers at $GATEWAY"

# A booking that ends before its check-in window is decided at its end, so the warm-up works with any
# window; demo step 4 is what needs the short one.
WINDOW=$(checkin_window_seconds)
if [ -n "$WINDOW" ] && [ "$WINDOW" -le 120 ]; then
  ok "check-in window is ${WINDOW} s (CHECKIN_WINDOW)"
else
  say "Note: booking-service runs with a check-in window of ${WINDOW:-?} s. That is fine for the warm-up, but"
  say "demo/demo.sh needs 1 minute: CHECKIN_WINDOW=PT1M docker compose up -d --wait booking-service"
fi

detect_auth
if $AUTH; then
  ok "auth is on (AUTH_ENABLED=true): writes use a Keycloak token of demo-admin"
else
  ok "auth is off (AUTH_ENABLED=false): no tokens needed"
fi

api GET /api/rooms
[ "$STATUS" == 200 ] || { show_problem; die "GET /api/rooms answered $STATUS"; }
ROOMS=$BODY

START=$(( $(date -u +%s) + LEAD ))
END=$START
ROOM_IDS=() ROOM_NAMES=() TITLES=() FROMS=() TOS=() PEOPLE=() EXPECTED=()
for entry in "${PLAN[@]}"; do
  IFS='|' read -r code title from to people <<< "$entry"
  # shellcheck disable=SC2016 # $p is a jq variable
  room=$(jqr --arg p "$code " 'first(.[] | select(.name | startswith($p))) | "\(.id)|\(.name)"' <<< "$ROOMS")
  [ -n "$room" ] || die "no room $code: the warm-up books seed rooms, which catalog creates on a fresh stack"
  ROOM_IDS+=("${room%%|*}")
  ROOM_NAMES+=("${room#*|}")
  TITLES+=("$title")
  FROMS+=("$(iso_at $((START + from * TENTH)))")
  TOS+=("$(iso_at $((START + to * TENTH)))")
  PEOPLE+=("$people")
  case "$title" in *"[no-show]"*) EXPECTED+=(NO_SHOW) ;; *) EXPECTED+=(CHECKED_IN) ;; esac
  [ $((START + to * TENTH)) -le "$END" ] || END=$((START + to * TENTH))
done
ROOM_IDS_JSON=$(printf '%s\n' "${ROOM_IDS[@]}" | jq -R . | jq -sc .)
SLOT="from=$(iso_at "$START")&to=$(iso_at "$END")"

# A room still booked in that slot, e.g. by a warm-up that was stopped and started again, would answer
# 409 halfway through. Those bookings fill the charts by themselves.
api GET "/api/bookings?$SLOT"
[ "$STATUS" == 200 ] || { show_problem; die "GET /api/bookings answered $STATUS"; }
# shellcheck disable=SC2016 # $rooms and $r are jq variables
busy=$(jqr --argjson rooms "$ROOM_IDS_JSON" '[.[] | .roomId as $r
  | select((.status == "CONFIRMED" or .status == "CHECKED_IN") and any($rooms[]; . == $r))]
  | max_by(.end) | .end // empty' <<< "$BODY")
[ -z "$busy" ] || die "a room of the warm-up is booked until $(clock "$busy") UTC, probably by an earlier warm-up whose bookings fill the charts too. For more, run it again after that."

# Bookings Over Time counts bookings by the day they were made: today's count before the warm-up, so the
# wait for analytics below can tell the warm-up's own bookings from earlier ones.
api GET "/api/analytics/bookings-per-day?days=1"
[ "$STATUS" == 200 ] || die "GET /api/analytics/bookings-per-day answered $STATUS"
CREATED_BEFORE=$(jqr '.[-1].count // 0' <<< "$BODY")

IDS=()
for i in "${!PLAN[@]}"; do
  create_booking "${ROOM_IDS[$i]}" "${TITLES[$i]}" "${FROMS[$i]}" "${TOS[$i]}" "${PEOPLE[$i]}"
  IDS+=("$BOOKING_ID")
  ok "$(printf '%s–%s UTC  %-20s %s' "$(clock "${FROMS[$i]}")" "$(clock "${TOS[$i]}")" "${ROOM_NAMES[$i]}" "${TITLES[$i]}")"
done
IDS_JSON=$(printf '%s\n' "${IDS[@]}" | jq -R . | jq -sc .)
look "Live Occupancy: the [attend] rooms fill up from $(clock "$(iso_at "$START")") UTC; Recent Bookings shows each status change"
say "waiting until all of them have ended, at $(clock "$(iso_at "$END")") UTC..."

# A no-show is decided once its window has passed and Booking has a later reading of the room, or after
# NO_SHOW_GRACE (2 min) without readings: 3 minutes after the end are plenty.
deadline=$((END + 180))
shown=()
while true; do
  now=$(date -u +%s)
  api GET "/api/bookings?$SLOT"
  if [ "$STATUS" == 200 ]; then
    # shellcheck disable=SC2016 # $ids, $id and $all are jq variables
    read -r -a statuses <<< "$(jqr --argjson ids "$IDS_JSON" \
      '. as $all | [$ids[] as $id | ($all[] | select(.id == $id) | .status) // "MISSING"] | join(" ")' <<< "$BODY")"
    open=0
    for i in "${!IDS[@]}"; do
      status=${statuses[$i]:-MISSING}
      if [ "$status" != "${shown[$i]:-CONFIRMED}" ]; then
        say "$(date -u +%H:%M:%S)  ${TITLES[$i]} in ${ROOM_NAMES[$i]}: $status"
        shown[i]=$status
      fi
      [ "$status" != CONFIRMED ] || open=$((open + 1))
    done
    [ "$open" -gt 0 ] || [ "$now" -lt "$END" ] || break
  fi
  [ "$now" -lt "$deadline" ] \
    || die "still CONFIRMED 3 minutes after the end. Booking decides from the readings it consumes: check 'docker compose ps' and 'docker compose logs booking-service sensor-simulator'"
  sleep 5
done
for i in "${!IDS[@]}"; do
  [ "${shown[$i]:-CONFIRMED}" == "${EXPECTED[$i]}" ] \
    || die "${TITLES[$i]} in ${ROOM_NAMES[$i]} ended ${shown[$i]:-CONFIRMED}, expected ${EXPECTED[$i]}"
done
attended=0
for outcome in "${EXPECTED[@]}"; do
  [ "$outcome" != CHECKED_IN ] || attended=$((attended + 1))
done
ok "all ${#IDS[@]} bookings have ended as planned: $attended CHECKED_IN, $((${#IDS[@]} - attended)) NO_SHOW"

# Analytics builds its numbers from the same events, normally within a second or two. The seeded demo
# history already gives the warm-up rooms booked hours and sets the no-show rate, so wait for the warm-up's
# own events instead: today's count must include its bookings, and analytics must have consumed everything
# on bookings.events, twice in a row (the status events leave booking's outbox within a second).
analytics_booking_lag() {
  MSYS_NO_PATHCONV=1 docker compose exec -T broker /opt/kafka/bin/kafka-consumer-groups.sh \
    --bootstrap-server localhost:9092 --describe --group analytics-service 2> /dev/null \
    | awk '$2 == "bookings.events" { lag += $6; seen = 1 } END { if (seen) print lag + 0 }'
}
deadline=$((SECONDS + 60))
settled=0
while true; do
  created=""
  api GET "/api/analytics/bookings-per-day?days=1"
  [ "$STATUS" != 200 ] || created=$(jqr '.[-1].count // 0' <<< "$BODY")
  if [ -n "$created" ] && [ "$created" -ge $((CREATED_BEFORE + ${#IDS[@]})) ] \
    && [ "$(analytics_booking_lag)" == 0 ]; then
    settled=$((settled + 1))
    [ "$settled" -lt 2 ] || break
  else
    settled=0
  fi
  [ "$SECONDS" -lt "$deadline" ] \
    || die "analytics does not show the warm-up after 60 s: check 'docker compose logs analytics-service'"
  sleep 2
done
api GET /api/analytics/kpis
[ "$STATUS" == 200 ] || die "GET /api/analytics/kpis answered $STATUS"
rate=$(jqr '.noShowRate7d // 0' <<< "$BODY")
# shellcheck disable=SC2016 # $r is a jq variable
ok "No-Show Rate (7 days): $(jqr -n --argjson r "$rate" '$r * 100 | round') %"
api GET "/api/analytics/top-rooms?days=7&limit=5"
[ "$STATUS" == 200 ] || die "GET /api/analytics/top-rooms answered $STATUS"
ok "Top Rooms (utilisation): $(jqr '[.[] | select(.bookedHours > 0)
  | "\(.roomName) \((.utilisation // 0) * 100 | round) %"] | join(", ")' <<< "$BODY")"
api GET "/api/analytics/booked-vs-used?days=7"
[ "$STATUS" == 200 ] || die "GET /api/analytics/booked-vs-used answered $STATUS"
ok "Booked vs Used: $(jqr '"\(map(.bookedHours) | add // 0 | . * 10 | round / 10) h booked, \(map(.usedHours) | add // 0 | . * 10 | round / 10) h used"' <<< "$BODY")"
look "the KPI tiles, Booked vs Used and Top Rooms have data for today: $DASHBOARD"

echo
echo "Warm-up complete. Run demo/demo.sh when you are ready."

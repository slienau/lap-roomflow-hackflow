#!/usr/bin/env bash
# Walks the 6 steps of the spec's demo scenario against the running stack, through the gateway
# (docs/services/dashboard.md#demo-script). Each step checks its own result and the script stops at
# the first one that is not green.
#
# Start the stack first, with the short check-in window the demo needs:
#   CHECKIN_WINDOW=PT1M docker compose up --build -d --wait
# then run from anywhere:
#   demo/demo.sh              pauses for Enter between steps (live demo)
#   demo/demo.sh --no-pause   runs straight through (rehearsal, CI-like checks)
# Env: GATEWAY (default http://localhost:8000), DASHBOARD (default http://localhost:8080), KEYCLOAK
# (default http://localhost:8180, only used when the gateway checks tokens, i.e. AUTH_ENABLED=true),
# MAILHOG (default http://localhost:8025; a missing mail there only warns, it never stops the demo).
# Needs bash, curl, jq and docker compose (step 5 stops and starts analytics-service).
set -euo pipefail

GATEWAY="${GATEWAY:-http://localhost:8000}"
GATEWAY="${GATEWAY%/}"
DASHBOARD="${DASHBOARD:-http://localhost:8080}"
KEYCLOAK="${KEYCLOAK:-http://localhost:8180}"
KEYCLOAK="${KEYCLOAK%/}"
MAILHOG="${MAILHOG:-http://localhost:8025}"
MAILHOG="${MAILHOG%/}"
PAUSE=true
[ -t 0 ] || PAUSE=false

for arg in "$@"; do
  case "$arg" in
    --no-pause) PAUSE=false ;;
    -h|--help) sed -n '2,14p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "unknown option: $arg (see --help)" >&2; exit 2 ;;
  esac
done

for tool in curl jq docker; do
  command -v "$tool" > /dev/null || { echo "$tool is required" >&2; exit 2; }
done

# docker compose needs the repo root (compose file and project name).
cd "$(dirname "$0")/.."

# --- output -------------------------------------------------------------------------------------

STEP=""
step() {
  STEP="$1"
  echo
  echo "=== Step $1: $2 ==="
}
say() { echo "  $*"; }
ok() { echo "  OK    $*"; }
look() { echo "  LOOK  $*"; }
warn() { echo "  WARN  $*"; }
die() {
  echo "  FAIL  $*" >&2
  echo >&2
  echo "Demo stopped in step $STEP." >&2
  exit 1
}
pause() {
  if $PAUSE; then
    echo
    read -r -p "  Press Enter for the next step... " _
  fi
}

# --- helpers ------------------------------------------------------------------------------------

# jq -r without the \r that jq.exe on Windows adds.
jqr() { jq -r "$@" | tr -d '\r'; }

# ISO instant N seconds from now (GNU date, then BSD date for macOS).
seconds_from_now() {
  date -u -d "+$1 seconds" +%Y-%m-%dT%H:%M:%SZ 2> /dev/null || date -u -v+"$1"S +%Y-%m-%dT%H:%M:%SZ
}
# ISO instant at minute MM (default 00) of the hour N hours after the run started. One fixed anchor,
# so instants computed at different moments of a run never land on different sides of an hour change.
ANCHOR=$(( $(date -u +%s) / 3600 * 3600 ))
hours_from_now() {
  local epoch=$((ANCHOR + $1 * 3600)) minute="${2:-00}"
  date -u -d "@$epoch" +%Y-%m-%dT%H:"$minute":00Z 2> /dev/null || date -u -r "$epoch" +%Y-%m-%dT%H:"$minute":00Z
}
# Time of an ISO instant as HH:MM UTC, for the output.
hhmm() { sed -E 's/^.*T([0-9]{2}:[0-9]{2}).*$/\1 UTC/' <<< "$1"; }

# Keycloak extension (docs/services/keycloak.md): when the gateway checks tokens (step 1 finds out), every
# write carries a token of demo-admin, whose role admin covers catalog and booking writes. Reads stay public.
AUTH=false
TOKEN=""
TOKEN_AT=0
fresh_token() {
  $AUTH || return 0
  # Tokens live 30 minutes; a new one after 20 keeps a long, paused live demo going.
  if [ -n "$TOKEN" ] && [ $((SECONDS - TOKEN_AT)) -lt 1200 ]; then
    return 0
  fi
  TOKEN=$(curl -sS --max-time 10 "$KEYCLOAK/realms/roomflow/protocol/openid-connect/token" \
    -d grant_type=password -d client_id=roomflow-cli -d username=demo-admin \
    --data-urlencode "password=${KEYCLOAK_DEMO_ADMIN_PASSWORD:-admin}" 2> /dev/null \
    | jqr '.access_token // empty' 2> /dev/null) || TOKEN=""
  [ -n "$TOKEN" ] || die "no token for demo-admin from Keycloak at $KEYCLOAK. Check 'docker compose ps keycloak', or restart the gateway without auth: AUTH_ENABLED=false docker compose up -d --wait gateway"
  TOKEN_AT=$SECONDS
}

# api METHOD PATH [BODY]: sets STATUS and BODY; never fails on an HTTP error status.
api() {
  local method="$1" path="$2" data="${3:-}" out
  local args=(-sS --max-time 15 -X "$method" -H 'Accept: application/json' -w '\n%{http_code}')
  [ -n "$data" ] && args+=(-H 'Content-Type: application/json' -d "$data")
  if [ "$method" != GET ] && $AUTH; then
    fresh_token
    args+=(-H "Authorization: Bearer $TOKEN")
  fi
  out=$(curl "${args[@]}" "$GATEWAY$path" 2>&1) || { STATUS=000; BODY="${out%$'\n'*}"; return 0; }
  out=$(tr -d '\r' <<< "$out")
  STATUS="${out##*$'\n'}"
  BODY="${out%$'\n'*}"
}

# Pretty Problem Details for the output.
show_problem() {
  if jq -e . <<< "$BODY" > /dev/null 2>&1; then
    jq . <<< "$BODY" | sed 's/^/        /'
  else
    echo "        $BODY"
  fi
}

# booking_json ROOM TITLE START END ATTENDEES
booking_json() {
  jq -cn --arg r "$1" --arg t "$2" --arg s "$3" --arg e "$4" --argjson n "$5" \
    '{roomId: $r, organizer: "demo@campus.example", title: $t, start: $s, end: $e, expectedAttendees: $n}'
}

CREATED_IN_BUILDING=0

# create_booking ROOM TITLE START END ATTENDEES: sets BOOKING_ID. Not in $(...): it counts the bookings.
# A room created a moment ago reaches Booking's replica through catalog.rooms, so Booking answers
# 400 UNKNOWN_ROOM until it arrives: eventual consistency, retried for up to 5 s.
create_booking() {
  local body deadline=$((SECONDS + 5)) tries=0
  body=$(booking_json "$@")
  while true; do
    api POST /api/bookings "$body"
    tries=$((tries + 1))
    if [ "$STATUS" == 400 ] && [ "$(jqr '.code // empty' <<< "$BODY" 2> /dev/null)" == UNKNOWN_ROOM ] \
      && [ "$SECONDS" -lt "$deadline" ]; then
      sleep 0.5
      continue
    fi
    break
  done
  [ "$STATUS" == 201 ] || { show_problem; die "POST /api/bookings ($2) answered $STATUS"; }
  if [ "$tries" -gt 1 ]; then
    say "(Booking knew the new room after $tries attempts: it learns rooms from catalog.rooms)"
  fi
  CREATED_IN_BUILDING=$((CREATED_IN_BUILDING + 1))
  BOOKING_ID=$(jqr '.id' <<< "$BODY")
}

# booking_status ID: sets BOOKING_STATUS.
booking_status() {
  api GET "/api/bookings/$1"
  [ "$STATUS" == 200 ] || die "GET /api/bookings/$1 answered $STATUS"
  BOOKING_STATUS=$(jqr '.status' <<< "$BODY")
}

# expect_rejection WHAT BODY STATUS [CODE]: POST /api/bookings must answer STATUS (and, if given, Problem
# Details with that code). Any other answer stops the demo. Leaves the answer in BODY.
expect_rejection() {
  local what="$1" body="$2" status="$3" code="${4:-}"
  api POST /api/bookings "$body"
  [ "$STATUS" == "$status" ] || { show_problem; die "$what answered $STATUS, expected $status"; }
  if [ -n "$code" ] && [ "$(jqr '.code // empty' <<< "$BODY" 2> /dev/null)" != "$code" ]; then
    show_problem
    die "$what answered $status without code $code"
  fi
}

# check_mail SUBJECT TEXT: waits up to 15 s for a mail with that subject in MailHog whose text contains
# TEXT (a room code, unique per run). Notification is an extension: a missing mail only warns.
check_mail() {
  local subject="$1" text="$2" deadline=$((SECONDS + 15)) out
  while true; do
    if ! out=$(curl -sSf --max-time 5 -G "$MAILHOG/api/v2/search" --data-urlencode kind=containing \
      --data-urlencode "query=$text" 2> /dev/null); then
      warn "MailHog does not answer at $MAILHOG, so no mail was checked (the demo goes on)"
      return 0
    fi
    # shellcheck disable=SC2016 # $s is a jq variable
    if jq -e --arg s "$subject" 'any(.items[]?; .Content.Headers.Subject[0]? == $s)' <<< "$out" > /dev/null 2>&1; then
      ok "MailHog has the mail '$subject'"
      return 0
    fi
    [ "$SECONDS" -lt "$deadline" ] || break
    sleep 1
  done
  warn "no mail '$subject' in MailHog after 15 s; see 'docker compose logs notification-service' (the demo goes on)"
}

# Bookings created in the demo building as analytics counts them (last 2 days, so midnight in the
# campus time zone during the run does not matter). Empty while analytics does not answer.
analytics_bookings_created() {
  api GET "/api/analytics/bookings-per-day?days=2&buildingId=$BUILDING"
  [ "$STATUS" == 200 ] || return 0
  jqr 'map(.count) | add // 0' <<< "$BODY" 2> /dev/null || true
}

# Check-in window of the running booking-service in seconds, from its container environment.
checkin_window_seconds() {
  local id window
  id=$(docker compose ps -q booking-service 2> /dev/null | head -1)
  [ -n "$id" ] || return 0
  window=$(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$id" 2> /dev/null \
    | tr -d '\r' | sed -n 's/^CHECKIN_WINDOW=//p' | head -1) || return 0
  if [[ "$window" =~ ^PT([0-9]+)M$ ]]; then echo $((BASH_REMATCH[1] * 60))
  elif [[ "$window" =~ ^PT([0-9]+)S$ ]]; then echo "${BASH_REMATCH[1]}"
  fi
}

service_health() {
  local id
  id=$(docker compose ps -q "$1" 2> /dev/null | head -1)
  [ -n "$id" ] || { echo missing; return; }
  # A container without a healthcheck counts once it runs.
  docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{if .State.Running}}healthy{{else}}{{.State.Status}}{{end}}{{end}}' "$id" 2> /dev/null | tr -d '\r'
}

# --- Step 1 -------------------------------------------------------------------------------------

step 1 "Start the system and open the dashboard"
api GET /api/buildings
if [ "$STATUS" != 200 ]; then
  say "The gateway at $GATEWAY does not answer (HTTP $STATUS). Start the stack first:"
  say "  CHECKIN_WINDOW=PT1M docker compose up --build -d --wait"
  die "stack not running"
fi
# Up to 90 s: right after 'up' or a previous run's step 5 a healthcheck may still say 'starting'.
for _ in $(seq 1 45); do
  unhealthy=""
  for service in catalog-service booking-service analytics-service sensor-simulator gateway dashboard; do
    state=$(service_health "$service")
    [ "$state" == healthy ] || unhealthy+=" $service($state)"
  done
  [ -z "$unhealthy" ] && break
  sleep 2
done
[ -z "$unhealthy" ] || die "not healthy:$unhealthy. Wait for 'docker compose up --wait' or check 'docker compose ps'."
ok "all services healthy, gateway answers at $GATEWAY"

WINDOW=$(checkin_window_seconds)
if [ -z "$WINDOW" ] || [ "$WINDOW" -gt 120 ]; then
  die "booking-service runs with a check-in window of ${WINDOW:-?} s; step 4 needs CHECKIN_WINDOW=PT1M. Restart with: CHECKIN_WINDOW=PT1M docker compose up -d --wait booking-service"
fi
ok "check-in window is ${WINDOW} s (CHECKIN_WINDOW)"
say "(the spec's 15 minutes, shortened for the live demo; without CHECKIN_WINDOW it stays PT15M)"

# A write without a token shows whether the gateway checks tokens: 401 with AUTH_ENABLED=true, otherwise
# catalog rejects the empty body with 400 and nothing is created.
api POST /api/buildings '{}'
if [ "$STATUS" == 401 ]; then
  AUTH=true
  fresh_token
  ok "auth is on (AUTH_ENABLED=true): writes use a Keycloak token of demo-admin, reads need none"
else
  ok "auth is off (AUTH_ENABLED=false): no tokens needed"
fi
look "open the dashboard: $DASHBOARD"
pause

# --- Step 2 -------------------------------------------------------------------------------------

step 2 "Create a building and a room; Booking accepts bookings for it"
# Number the run after the Demo Halls that already exist, so its rooms get codes of their own
# (D1-101, D2-101, ...), like the seed rooms' A- and B- codes, and the dashboard can tell the runs
# apart on a stack that ran the demo before.
api GET /api/buildings
[ "$STATUS" == 200 ] || { show_problem; die "GET /api/buildings answered $STATUS"; }
RUN=$(jqr '[.[] | select(.name | startswith("Demo Hall "))] | length + 1' <<< "$BODY")
CODE1="D$RUN-101"
CODE2="D$RUN-102"
api POST /api/buildings "$(jq -cn --arg n "Demo Hall $RUN" '{name: $n, address: "1 Demo Street"}')"
[ "$STATUS" == 201 ] || { show_problem; die "POST /api/buildings answered $STATUS"; }
BUILDING=$(jqr '.id' <<< "$BODY")
ok "building 'Demo Hall $RUN' created: $BUILDING"

room_json() {
  jq -cn --arg b "$BUILDING" --arg n "$1" --argjson c "$2" --arg t "$3" \
    '{buildingId: $b, name: $n, capacity: $c, type: $t, equipment: ["projector"]}'
}
ROOM_CAPACITY=30
api POST /api/rooms "$(room_json "$CODE1 Demo Lecture Room" "$ROOM_CAPACITY" LECTURE)"
[ "$STATUS" == 201 ] || { show_problem; die "POST /api/rooms answered $STATUS"; }
ROOM=$(jqr '.id' <<< "$BODY")
ok "room '$CODE1 Demo Lecture Room' (capacity $ROOM_CAPACITY) created: $ROOM"

FIRST_START=$(hours_from_now 3)
FIRST_END=$(hours_from_now 4)
create_booking "$ROOM" "Kick-off meeting" "$FIRST_START" "$FIRST_END" 12
FIRST=$BOOKING_ID
booking_status "$FIRST"
ok "Booking accepted a booking for the new room: $(hhmm "$FIRST_START")–$(hhmm "$FIRST_END"), status $BOOKING_STATUS"
look "the new building appears in the building filter; $CODE1 in Live Occupancy as a compact row '0 / $ROOM_CAPACITY' without a bar: only rooms with people get one"
look "MailHog $MAILHOG: 'Booking confirmed: Kick-off meeting' to the organizer (notification extension)"
check_mail "Booking confirmed: Kick-off meeting" "$CODE1"
pause

# --- Step 3 -------------------------------------------------------------------------------------

step 3 "Two bookings, one overlapping: the second is rejected with 409; then capacity and validation"
SECOND_START=$(hours_from_now 5)
SECOND_END=$(hours_from_now 6)
create_booking "$ROOM" "Lecture: distributed systems" "$SECOND_START" "$SECOND_END" 25
SECOND=$BOOKING_ID
ok "booking $(hhmm "$SECOND_START")–$(hhmm "$SECOND_END") accepted: $SECOND"

OVERLAP_START=$(hours_from_now 5 30)
expect_rejection "the overlapping booking" \
  "$(booking_json "$ROOM" "Overlapping study group" "$OVERLAP_START" "$SECOND_END" 5)" 409 BOOKING_OVERLAP
ok "booking $(hhmm "$OVERLAP_START")–$(hhmm "$SECOND_END") rejected with 409 Problem Details:"
show_problem

# Business rule: no more attendees than the room's capacity. A free slot, so only this rule applies.
TOO_MANY=$((ROOM_CAPACITY + 1))
expect_rejection "the booking for $TOO_MANY attendees" \
  "$(booking_json "$ROOM" "Too many attendees" "$(hours_from_now 10)" "$(hours_from_now 11)" "$TOO_MANY")" \
  409 CAPACITY_EXCEEDED
ok "booking for $TOO_MANY attendees in $CODE1 (capacity $ROOM_CAPACITY) rejected with 409:"
show_problem

# Validation: one request with two invalid fields; the 400 lists every invalid field at once.
expect_rejection "the invalid booking" \
  "$(booking_json "$ROOM" "Invalid booking" "$(hours_from_now 12)" "$(hours_from_now 11)" 5 \
    | jq -c '.organizer = "not-an-email"')" 400
fields=$(jqr '[.errors[]?.field] | sort | join(",")' <<< "$BODY" 2> /dev/null || true)
[ "$fields" == "end,organizer" ] || { show_problem; die "the 400 lists the fields '$fields', expected end and organizer"; }
ok "booking with end before start and organizer 'not-an-email' rejected with 400, both fields in 'errors':"
show_problem
say "(rejected requests create nothing: step 5 counts exactly the bookings the script created)"
pause

# --- Step 4 -------------------------------------------------------------------------------------

step 4 "The simulator runs: one booking becomes CHECKED_IN, another NO_SHOW"
api POST /api/rooms "$(room_json "$CODE2 Demo Meeting Room" 8 MEETING)"
[ "$STATUS" == 201 ] || { show_problem; die "POST /api/rooms answered $STATUS"; }
ROOM2=$(jqr '.id' <<< "$BODY")
ok "second room '$CODE2 Demo Meeting Room' created: $ROOM2"

LEAD=30
START=$(seconds_from_now "$LEAD")
END=$(seconds_from_now $((LEAD + 1800)))
create_booking "$ROOM" "Team sync [attend]" "$START" "$END" 6
ATTEND=$BOOKING_ID
create_booking "$ROOM2" "Forgotten meeting [no-show]" "$START" "$END" 4
NOSHOW=$BOOKING_ID
ok "both start at $(hhmm "$START") (in ${LEAD} s):"
say "  [attend]  in $CODE1: $ATTEND  (the simulator puts people in the room)"
say "  [no-show] in $CODE2: $NOSHOW  (the room stays empty)"
look "Live Occupancy: $CODE1 fills up shortly after the start; KPI tiles 'Rooms Occupied' and 'No-Show Rate'"

# Check-in happens with the first reading after the start. The no-show is due once the window has
# passed and a later reading was processed (or NO_SHOW_GRACE passed without one).
deadline=$((SECONDS + LEAD + WINDOW + 240))
attend_status="" noshow_status="" shown=""
while [ "$SECONDS" -lt "$deadline" ]; do
  booking_status "$ATTEND"
  attend_status=$BOOKING_STATUS
  booking_status "$NOSHOW"
  noshow_status=$BOOKING_STATUS
  if [ "$shown" != "$attend_status/$noshow_status" ]; then
    shown="$attend_status/$noshow_status"
    say "$(date -u +%H:%M:%S)  [attend] $attend_status  [no-show] $noshow_status"
  fi
  if [ "$attend_status" != CONFIRMED ] && [ "$noshow_status" != CONFIRMED ]; then
    break
  fi
  sleep 3
done
[ "$attend_status" == CHECKED_IN ] || die "[attend] booking ended $attend_status, expected CHECKED_IN"
[ "$noshow_status" == NO_SHOW ] || die "[no-show] booking ended $noshow_status, expected NO_SHOW"
ok "[attend] booking is CHECKED_IN, [no-show] booking is NO_SHOW"
look "the dashboard updated within one refresh: occupancy of $CODE1, no-show rate"
look "MailHog $MAILHOG: 'No-show warning: Forgotten meeting [no-show]' to the organizer"
check_mail "No-show warning: Forgotten meeting [no-show]" "$CODE2"
pause

# --- Step 5 -------------------------------------------------------------------------------------

step 5 "Stop Analytics, create bookings, restart it: the dashboard catches up"
before=""
for _ in $(seq 1 20); do
  before=$(analytics_bookings_created)
  [ "$before" == "$CREATED_IN_BUILDING" ] && break
  sleep 1
done
[ "$before" == "$CREATED_IN_BUILDING" ] || die "analytics counts ${before:-no} bookings in the demo building before the stop, expected $CREATED_IN_BUILDING"
ok "analytics counts $before bookings created in the demo building"

# Whatever stops the script from here on (a failed step, Ctrl+C in the pause), analytics comes back.
restart_analytics() { docker compose start analytics-service > /dev/null 2>&1 || true; }
trap restart_analytics EXIT
docker compose stop analytics-service > /dev/null 2>&1 || die "docker compose stop analytics-service failed"
ok "analytics-service stopped"
look "the dashboard shows the 'analytics unavailable' banner and dims its charts"
for hour in 7 8 9; do
  create_booking "$ROOM2" "Booked while analytics is down" "$(hours_from_now "$hour")" "$(hours_from_now $((hour + 1)))" 3
done
ok "3 bookings created in $CODE2 while analytics is down (Booking and the gateway keep working)"
pause

docker compose start analytics-service > /dev/null 2>&1 || die "docker compose start analytics-service failed"
trap - EXIT
say "analytics-service starting; it reads the events it missed from Kafka..."
after=""
deadline=$((SECONDS + 120))
while [ "$SECONDS" -lt "$deadline" ]; do
  after=$(analytics_bookings_created)
  [ "$after" == "$CREATED_IN_BUILDING" ] && break
  sleep 2
done
[ "$after" == "$CREATED_IN_BUILDING" ] || die "analytics counts ${after:-no} bookings after the restart, expected $CREATED_IN_BUILDING"
ok "analytics caught up: $after bookings in the demo building (was $before)"
for _ in $(seq 1 45); do
  [ "$(service_health analytics-service)" == healthy ] && break
  sleep 2
done
[ "$(service_health analytics-service)" == healthy ] || die "analytics-service answers but its healthcheck is not healthy after 90 s"
look "the banner disappears by itself and 'Bookings Over Time' shows today's new bookings"
pause

# --- Step 6 -------------------------------------------------------------------------------------

step 6 "Delete the room: its future bookings are cancelled"
api DELETE "/api/rooms/$ROOM"
[ "$STATUS" == 204 ] || { show_problem; die "DELETE /api/rooms/$ROOM answered $STATUS"; }
ok "room $CODE1 deleted"

# Booking cancels them when it consumes ROOM_DELETED from catalog.rooms.
deadline=$((SECONDS + 30))
while [ "$SECONDS" -lt "$deadline" ]; do
  api GET "/api/bookings?roomId=$ROOM"
  [ "$STATUS" == 200 ] || die "GET /api/bookings?roomId=$ROOM answered $STATUS"
  # shellcheck disable=SC2016 # $a and $b are jq variables
  pending=$(jqr --arg a "$FIRST" --arg b "$SECOND" '[.[] | select((.id == $a or .id == $b) and .status != "CANCELLED")] | length' <<< "$BODY")
  [ "$pending" == 0 ] && break
  sleep 1
done
say "bookings of $CODE1:"
jqr '.[] | "        \(.status | . + (" " * (12 - length)))\(.start)  \(.title)"' <<< "$BODY"
[ "$pending" == 0 ] || die "the future bookings of the deleted room are not CANCELLED"
# shellcheck disable=SC2016 # $a is a jq variable
[ "$(jqr --arg a "$ATTEND" '.[] | select(.id == $a) | .status' <<< "$BODY")" == CHECKED_IN ] \
  || die "the checked-in [attend] booking did not keep its status"
ok "both future bookings are CANCELLED; the checked-in [attend] booking keeps its status"
look "$CODE1 disappears from Live Occupancy and from the charts"

echo
echo "Demo complete: all 6 steps green."

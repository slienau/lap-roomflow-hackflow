# shellcheck shell=bash
# Helpers shared by demo/demo.sh and demo/warmup.sh (docs/services/dashboard.md#demo-script): requests
# through the gateway, the Keycloak token, bookings and the state of the compose services. Both scripts
# source it after changing to the repository root, where docker compose finds the compose file, and
# define say and die, which the helpers call.

GATEWAY="${GATEWAY:-http://localhost:8000}"
GATEWAY="${GATEWAY%/}"
# shellcheck disable=SC2034 # used by the scripts that source this file, in their LOOK lines
DASHBOARD="${DASHBOARD:-http://localhost:8080}"
KEYCLOAK="${KEYCLOAK:-http://localhost:8180}"
KEYCLOAK="${KEYCLOAK%/}"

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
# ISO instant of a Unix time in seconds.
iso_at() {
  date -u -d "@$1" +%Y-%m-%dT%H:%M:%SZ 2> /dev/null || date -u -r "$1" +%Y-%m-%dT%H:%M:%SZ
}
# Time of an ISO instant as HH:MM UTC, for the output.
hhmm() { sed -E 's/^.*T([0-9]{2}:[0-9]{2}).*$/\1 UTC/' <<< "$1"; }

# Keycloak extension (docs/services/keycloak.md): when the gateway checks tokens (detect_auth finds out),
# every write carries a token of demo-admin, whose role admin covers catalog and booking writes. Reads
# stay public.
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
  [ -n "$TOKEN" ] || die "no token for demo-admin from Keycloak at $KEYCLOAK. Check 'docker compose ps keycloak', or restart the gateway without auth: AUTH_ENABLED=false docker compose up -d --wait --no-deps gateway"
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

# Bookings this run created (demo step 5 compares them with what analytics counts).
BOOKINGS_CREATED=0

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
  BOOKINGS_CREATED=$((BOOKINGS_CREATED + 1))
  # shellcheck disable=SC2034 # read by the scripts that source this file
  BOOKING_ID=$(jqr '.id' <<< "$BODY")
}

# booking_status ID: sets BOOKING_STATUS.
booking_status() {
  api GET "/api/bookings/$1"
  [ "$STATUS" == 200 ] || die "GET /api/bookings/$1 answered $STATUS"
  # shellcheck disable=SC2034 # read by the scripts that source this file
  BOOKING_STATUS=$(jqr '.status' <<< "$BODY")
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

# require_stack SERVICE...: the gateway answers and the given services are healthy. Waits up to 90 s,
# because right after 'up' or a previous demo's step 5 a healthcheck may still say 'starting'.
require_stack() {
  local unhealthy state service
  api GET /api/buildings
  if [ "$STATUS" != 200 ]; then
    say "The gateway at $GATEWAY does not answer (HTTP $STATUS). Start the stack first:"
    say "  CHECKIN_WINDOW=PT1M docker compose up --build -d --wait"
    die "stack not running"
  fi
  for _ in $(seq 1 45); do
    unhealthy=""
    for service in "$@"; do
      state=$(service_health "$service")
      [ "$state" == healthy ] || unhealthy+=" $service($state)"
    done
    [ -z "$unhealthy" ] && break
    sleep 2
  done
  [ -z "$unhealthy" ] || die "not healthy:$unhealthy. Wait for 'docker compose up --wait' or check 'docker compose ps'."
}

# Whether the gateway checks tokens: a write without a token answers 401 with AUTH_ENABLED=true;
# otherwise catalog rejects the empty body with 400 and nothing is created. Sets AUTH, and with auth on
# fetches the first token.
detect_auth() {
  api POST /api/buildings '{}'
  if [ "$STATUS" == 401 ]; then
    AUTH=true
    fresh_token
  fi
}

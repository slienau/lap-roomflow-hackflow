#!/usr/bin/env bash
# Exports the OpenAPI specs of the REST services for the hand-in (docs/services/infrastructure.md#openapi-export):
# fetches /api/docs/{service} through the gateway of the running stack and writes openapi/{service}.yaml.
# The specs' server is set to the gateway's /api prefix, so the paths in them work as written.
#
# Usage: scripts/export-openapi.sh            (stack running: docker compose up --build -d)
# Env: GATEWAY (default http://localhost:8000).
# Needs curl, jq, and python3 with PyYAML or mikefarah yq v4 to write YAML.
set -euo pipefail

GATEWAY="${GATEWAY:-http://localhost:8000}"
SERVICES=(catalog booking analytics)
OUT_DIR=openapi

cd "$(dirname "$0")/.."

for tool in curl jq; do
  command -v "$tool" > /dev/null || { echo "$tool is required" >&2; exit 2; }
done

# JSON on stdin -> YAML on stdout, keeping the key order springdoc produced.
if python3 -c 'import yaml' 2> /dev/null; then
  to_yaml() { python3 -c 'import json, sys, yaml; yaml.safe_dump(json.load(sys.stdin), sys.stdout, sort_keys=False, allow_unicode=True, width=120)'; }
elif command -v yq > /dev/null && yq --version 2>&1 | grep -q mikefarah; then
  to_yaml() { yq -P -o yaml '.'; }
else
  echo "Need python3 with PyYAML (pip install pyyaml) or mikefarah yq v4 (brew install yq) to write YAML." >&2
  exit 2
fi

mkdir -p "$OUT_DIR"
failed=0
for service in "${SERVICES[@]}"; do
  url="$GATEWAY/api/docs/$service"
  if ! spec=$(curl -fsS "$url" 2>&1); then
    echo "FAIL  $service: $url did not answer: $spec"
    failed=1
    continue
  fi
  if ! jq -e '.openapi and .paths' > /dev/null 2>&1 <<< "$spec"; then
    echo "FAIL  $service: $url did not return an OpenAPI document"
    failed=1
    continue
  fi
  paths=$(jq '.paths | length' <<< "$spec")
  # springdoc fills in the service's internal address; clients reach the paths through the gateway.
  jq --arg url "$GATEWAY/api" '.servers = [{url: $url, description: "RoomFlow gateway"}]' <<< "$spec" \
    | to_yaml > "$OUT_DIR/$service.yaml"
  if [ "$paths" -eq 0 ]; then
    echo "WARN  $service: spec has no paths yet, wrote $OUT_DIR/$service.yaml anyway"
    failed=1
  else
    echo "OK    $service: $paths paths -> $OUT_DIR/$service.yaml"
  fi
done

if [ "$failed" -ne 0 ]; then
  echo "Not every spec was exported completely; don't commit the result for the hand-in yet."
  exit 1
fi
echo "All specs exported. Commit $OUT_DIR/ for the hand-in."

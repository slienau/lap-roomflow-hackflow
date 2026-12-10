#!/usr/bin/env bash
# Exports the OpenAPI specs of the REST services for the hand-in (docs/services/infrastructure.md#openapi-export):
# fetches /api/docs/{service} through the gateway of the running stack and writes openapi/{service}.yaml.
# The specs' server is set to the gateway's /api prefix (http://localhost:8000/api), so the paths in them
# work as written. openapi/ is only replaced when all three specs were exported completely.
#
# Usage: scripts/export-openapi.sh            (stack running: docker compose up --build -d)
# Env: GATEWAY (default http://localhost:8000).
# Needs curl, jq, and Python 3 with PyYAML (python3, python or py -3) or mikefarah yq v4 to write YAML.
set -euo pipefail

GATEWAY="${GATEWAY:-http://localhost:8000}"
GATEWAY="${GATEWAY%/}"
# Written into every spec, independent of where the script ran (GATEWAY may be a container-internal address).
PUBLIC_SERVER="http://localhost:8000/api"
SERVICES=(catalog booking analytics)
OUT_DIR=openapi

cd "$(dirname "$0")/.."

for tool in curl jq; do
  command -v "$tool" > /dev/null || { echo "$tool is required" >&2; exit 2; }
done

# JSON on stdin -> YAML on stdout, keeping the key order springdoc produced.
# On Windows (Git Bash) python3 is often only the Microsoft Store alias, so python and the py launcher
# are tried as well; the first interpreter that can import yaml wins.
PYTHON=()
for candidate in python3 python "py -3"; do
  read -ra cmd <<< "$candidate"
  if command -v "${cmd[0]}" > /dev/null && "${cmd[@]}" -c 'import yaml' > /dev/null 2>&1; then
    PYTHON=("${cmd[@]}")
    break
  fi
done
if [ ${#PYTHON[@]} -gt 0 ]; then
  # Bytes in, UTF-8 with LF out: native Windows Python would otherwise use the locale code page and CRLF.
  to_yaml() { "${PYTHON[@]}" -c 'import io, json, sys, yaml; out = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", newline="\n"); yaml.safe_dump(json.load(sys.stdin.buffer), out, sort_keys=False, allow_unicode=True, width=120); out.flush()'; }
elif command -v yq > /dev/null && yq --version 2>&1 | grep -q mikefarah; then
  to_yaml() { yq -P -o yaml '.'; }
else
  echo "Need Python 3 with PyYAML (pip install pyyaml; on Windows: py -m pip install --user pyyaml) or mikefarah yq v4 (brew install yq) to write YAML." >&2
  exit 2
fi

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
failed=0
for service in "${SERVICES[@]}"; do
  url="$GATEWAY/api/docs/$service"
  if ! curl -fsS --connect-timeout 5 --max-time 30 -o "$tmp/$service.json" "$url" 2> "$tmp/curl.err"; then
    echo "FAIL  $service: $url did not answer: $(cat "$tmp/curl.err")"
    failed=1
    continue
  fi
  if ! jq -e '.openapi and .paths' "$tmp/$service.json" > /dev/null 2>&1; then
    echo "FAIL  $service: $url did not return an OpenAPI document"
    failed=1
    continue
  fi
  paths=$(jq '.paths | length' "$tmp/$service.json")
  if [ "$paths" -eq 0 ]; then
    echo "FAIL  $service: spec has no paths yet"
    failed=1
    continue
  fi
  # The gateway serves the spec with the relative server /api and an optional bearer scheme (OpenApiSpecFilter,
  # docs/api.md#openapi); the hand-in files name the absolute gateway address instead.
  if ! jq --arg url "$PUBLIC_SERVER" '.servers = [{url: $url, description: "RoomFlow gateway"}]' "$tmp/$service.json" \
      | to_yaml > "$tmp/$service.yaml"; then
    echo "FAIL  $service: could not convert the spec to YAML"
    failed=1
    continue
  fi
  echo "OK    $service: $paths paths"
done

if [ "$failed" -ne 0 ]; then
  echo "Not every spec was exported completely; $OUT_DIR/ was left unchanged."
  exit 1
fi
mkdir -p "$OUT_DIR"
for service in "${SERVICES[@]}"; do mv "$tmp/$service.yaml" "$OUT_DIR/$service.yaml"; done
echo "All specs exported to $OUT_DIR/. Commit it for the hand-in."

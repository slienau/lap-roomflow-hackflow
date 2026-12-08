#!/usr/bin/env bash
# Fails if service or dashboard code hard-codes a URL, host, port, credential or interval
# (docs/guidelines.md#configuration, docs/services/infrastructure.md#acceptance-criteria).
# Those belong in application.yaml as ${VAR:default}, or in vite/nginx config for the dashboard.
# Scans main sources only, skips comment lines. A line that really needs a literal can end with
# `config-check: ok <reason>`.
# Usage: scripts/check-hardcoded-config.sh   (runs in CI)
set -euo pipefail
cd "$(dirname "$0")/.."

patterns=(
  'https?://'                                   # absolute URLs
  '\blocalhost\b|127\.0\.0\.1'                  # local hosts
  '\b[a-z][a-z-]*:(9092|5432|8080|8000)\b'      # compose host:port
  'jdbc:'                                       # JDBC URLs
  '(password|passwd|secret|token)"?\s*[=:,]\s*"[^"$]+"'  # credential literals
  'Duration\.(of[A-Za-z]+|parse)\('             # durations in code
  'fixed(Rate|Delay)\s*=\s*[0-9]'               # @Scheduled with a literal interval
  'Thread\.sleep\('                             # waiting with a literal interval
  '\b(setTimeout|setInterval)\([^)]*,\s*[0-9]'  # dashboard timers with a literal interval
)
pattern=$(IFS='|'; echo "${patterns[*]}")

sources=()
for dir in */src/main/java dashboard/src; do
  [ -d "$dir" ] && sources+=("$dir")
done

hits=$(grep -rnIiE --include='*.java' --include='*.ts' "$pattern" "${sources[@]}" \
  | grep -vE '^[^:]+:[0-9]+:\s*(//|\*|/\*)' \
  | grep -v 'config-check: ok' || true)

if [ -n "$hits" ]; then
  while IFS= read -r hit; do
    file=${hit%%:*}; rest=${hit#*:}; line=${rest%%:*}
    echo "::error file=$file,line=$line::hard-coded configuration, move it to application.yaml: ${rest#*:}"
  done <<< "$hits"
  echo "Hard-coded configuration found (docs/guidelines.md#configuration)."
  exit 1
fi
echo "No hard-coded URLs, hosts, credentials or intervals in ${sources[*]}."

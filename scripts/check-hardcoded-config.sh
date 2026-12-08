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
  'https?://'                                                  # absolute URLs
  '\blocalhost\b|127\.0\.0\.1'                                 # local hosts
  '(//|["'"'"'`@:=])[a-z][a-z.-][a-z0-9.-]*:[0-9]{2,5}\b'        # host:port in a string, URL, template or ${VAR:default}
  'jdbc:'                                                      # JDBC URLs
  "(password|passwd|secret|token)[\"']?\\s*[=:,(]\\s*[\"'][^\"'\$]+[\"']"  # credential literals
  'Duration\.(of[A-Za-z]+\(\s*[0-9]|parse\(\s*")'                # durations from literals
  '(fixed(Rate|Delay)|initialDelay)(String)?\s*=\s*"?[0-9]'       # @Scheduled with a literal interval
  'cron\s*=\s*"[^$]'                                           # @Scheduled with a literal cron
  '\.(plus|minus)(Millis|Seconds|Minutes|Hours)\(\s*[0-9]'       # time arithmetic with a literal (days are calendar logic)
  'Thread\.sleep\(|TimeUnit\.[A-Z]+\.sleep\('                     # waiting
  'BackOff\(\s*[0-9]'                                            # retry back-off literals
  '\b(setTimeout|setInterval)\(.*,\s*[1-9][0-9_]{2,}\s*\)'       # dashboard timers with a literal interval (>= 100 ms)
  '^\s*\},\s*[1-9][0-9_]{2,}\s*\)'                                 # ...whose interval sits on the closing line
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
    case "$file" in
      *.ts) where="vite.config.ts or the Nginx config" ;;
      *) where="application.yaml as \${VAR:default}" ;;
    esac
    echo "::error file=$file,line=$line::hard-coded configuration, move it to $where: ${rest#*:}"
  done <<< "$hits"
  echo "Hard-coded configuration found (docs/guidelines.md#configuration)."
  exit 1
fi
echo "No hard-coded URLs, hosts, credentials or intervals in ${sources[*]}."

#!/usr/bin/env bash
set -euo pipefail

target_url="${1:-http://127.0.0.1:8080/healthz}"
request_count="${2:-120}"
concurrency="${3:-8}"

tmp_file=$(mktemp)
sorted_file=$(mktemp)
trap 'rm -f "$tmp_file" "$sorted_file"' EXIT

seq 1 "$request_count" |
  xargs -P "$concurrency" -I{} sh -c \
  'curl --fail --silent --show-error --max-time 5 -o /dev/null -w "%{http_code} %{time_total}\n" "$0"' "$target_url" > "$tmp_file"

total=$(wc -l < "$tmp_file")
failed=$(awk '$1 != 200 {n++} END {print n+0}' "$tmp_file")
awk '$1 == 200 {print $2}' "$tmp_file" | sort -n > "$sorted_file"
success=$(wc -l < "$sorted_file")

percentile() {
  local ratio="$1"
  local index
  index=$(awk -v n="$success" -v p="$ratio" 'BEGIN {i=int(n*p+0.999999); if (i < 1) i=1; print i}')
  awk -v i="$index" 'NR == i {print; exit}' "$sorted_file"
}

printf 'requests=%s success=%s failed=%s p50_seconds=%s p95_seconds=%s p99_seconds=%s\n' \
  "$total" "$success" "$failed" "$(percentile 0.50)" "$(percentile 0.95)" "$(percentile 0.99)"
test "$failed" -eq 0

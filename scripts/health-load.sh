#!/usr/bin/env bash
# 用 curl 并发压一个接口，输出状态码分布和成功请求的 p50/p95/p99 耗时。
# 用法：health-load.sh <url> [请求数] [并发数]
# 可选环境变量：LOAD_METHOD（默认 GET）、LOAD_BODY（JSON 请求体）、LOAD_TOKEN（Bearer token）。
set -euo pipefail

target_url="${1:-http://127.0.0.1:8080/healthz}"
request_count="${2:-120}"
concurrency="${3:-8}"
export LOAD_METHOD="${LOAD_METHOD:-GET}" LOAD_BODY="${LOAD_BODY:-}" LOAD_TOKEN="${LOAD_TOKEN:-}"

tmp_file=$(mktemp)
sorted_file=$(mktemp)
trap 'rm -f "$tmp_file" "$sorted_file"' EXIT

# 不用 --fail 并吞掉 curl 退出码：非 200 和超时（记为 000）也要计入分布，否则 xargs 失败会让脚本在出汇总前退出。
seq 1 "$request_count" |
  xargs -P "$concurrency" -I{} sh -c '
    set -- --silent --show-error --max-time 5 -o /dev/null -w "%{http_code} %{time_total}\n" -X "$LOAD_METHOD"
    if [ -n "$LOAD_TOKEN" ]; then set -- "$@" -H "Authorization: Bearer $LOAD_TOKEN"; fi
    if [ -n "$LOAD_BODY" ]; then set -- "$@" -H "Content-Type: application/json" --data "$LOAD_BODY"; fi
    curl "$@" "$0" || true' "$target_url" > "$tmp_file"

total=$(wc -l < "$tmp_file")
failed=$(awk '$1 != 200 {n++} END {print n+0}' "$tmp_file")
codes=$(awk '{c[$1]++} END {for (k in c) printf "%s%s:%d", (n++ ? "," : ""), k, c[k]}' "$tmp_file")
awk '$1 == 200 {print $2}' "$tmp_file" | sort -n > "$sorted_file"
success=$(wc -l < "$sorted_file")

percentile() {
  local ratio="$1"
  local index
  index=$(awk -v n="$success" -v p="$ratio" 'BEGIN {i=int(n*p+0.999999); if (i < 1) i=1; print i}')
  awk -v i="$index" 'NR == i {print; exit}' "$sorted_file"
}

printf 'requests=%s success=%s failed=%s codes=%s p50_seconds=%s p95_seconds=%s p99_seconds=%s\n' \
  "$total" "$success" "$failed" "$codes" "$(percentile 0.50)" "$(percentile 0.95)" "$(percentile 0.99)"
test "$failed" -eq 0

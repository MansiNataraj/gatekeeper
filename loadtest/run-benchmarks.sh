#!/usr/bin/env bash
# Runs the k6 scenarios against a running stack and prints one Markdown table row per scenario.
# Paste the output into the benchmark table in the README.
#
#   docker compose up -d --build
#   ./loadtest/run-benchmarks.sh
#
# Needs k6 and jq. Override BASE_URL, DURATION, ADMIN_USER or ADMIN_PASSWORD through the environment.
set -euo pipefail

cd "$(dirname "$0")/.."
BASE_URL="${BASE_URL:-http://localhost:8080}"
DURATION="${DURATION:-30s}"
mkdir -p loadtest/results

echo "| Route | Algorithm | Target RPS | Achieved RPS | p50 (ms) | p95 (ms) | p99 (ms) | Allowed | Blocked (429) | Error rate |"
echo "|---|---|---|---|---|---|---|---|---|---|"

run() {
  local route="$1" algorithm="$2" rate="$3"
  local out="loadtest/results/$(echo "$route" | tr '/' '-' | sed 's/^-//')-$rate.json"
  k6 run --quiet \
    -e BASE_URL="$BASE_URL" -e ROUTE="$route" -e RATE="$rate" -e DURATION="$DURATION" \
    --summary-export="$out" loadtest/k6-gatekeeper.js > /dev/null
  jq -r --arg route "$route" --arg algo "$algorithm" --arg rate "$rate" '
    "| \($route) | \($algo) | \($rate) | \(.metrics.http_reqs.rate | floor) | "
    + "\(.metrics.http_req_duration.med * 100 | round / 100) | "
    + "\(.metrics.http_req_duration["p(95)"] * 100 | round / 100) | "
    + "\(.metrics.http_req_duration["p(99)"] * 100 | round / 100) | "
    + "\(.metrics.gk_allowed.count // 0) | \(.metrics.gk_blocked.count // 0) | "
    + "\((.metrics.http_req_failed.value // 0) * 100 | round / 100)% |"
  ' "$out"
}

for rate in 200 500 1000; do
  run /api/bench/token-bucket "Token bucket" "$rate"
  run /api/bench/sliding-window "Sliding window" "$rate"
done

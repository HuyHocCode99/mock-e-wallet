#!/usr/bin/env bash
# Runs ONE JMeter scenario in non-GUI mode, then checks correctness.
# Usage: loadtest/scripts/run.sh A|B|C|D      (optional: THREADS=..., DURATION=... seconds)
# Prerequisites: app running with profile loadtest, seed done (loadtest/data/ exists), jmeter on PATH.
set -euo pipefail

SCENARIO="${1:?usage: run.sh A|B|C|D}"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
DATA="$ROOT/loadtest/data"
STAMP="$(date +%Y%m%d-%H%M%S)"
OUT="$ROOT/loadtest/results/$SCENARIO-$STAMP"
REPORT="$ROOT/loadtest/reports/$SCENARIO-$STAMP"

[[ -f "$DATA/loadtest.properties" ]] || { echo "Missing $DATA/loadtest.properties: run the seeder first"; exit 1; }
command -v jmeter >/dev/null || { echo "jmeter not found on PATH"; exit 1; }

case "$SCENARIO" in
  A) ARGS=(-Ja.threads="${THREADS:-500}" -Jduration="${DURATION:-60}") ;;
  B) ARGS=(-Jb.threads="${THREADS:-300}" -Jduration="${DURATION:-60}") ;;
  C) ARGS=(-Jc.threads="${THREADS:-200}") ;;               # needs a freshly seeded drain source
  D) ARGS=(-Jd.threads="${THREADS:-50}" -Jd.key="dup-$STAMP") ;;
  *) echo "Unknown scenario $SCENARIO"; exit 1 ;;
esac

mkdir -p "$OUT" "$(dirname "$REPORT")"   # JMeter refuses to create the report parent itself
echo ">> Scenario $SCENARIO -> report: $REPORT/index.html"
jmeter -n -t "$ROOT/loadtest/jmeter/wallet-load.jmx" \
       -q "$DATA/loadtest.properties" -Jdata.dir="$DATA" -Jrampup="${RAMPUP:-10}" "${ARGS[@]}" \
       -l "$OUT/results.jtl" -j "$OUT/jmeter.log" -e -o "$REPORT"

echo ">> Response codes (from results.jtl):"
awk -F, 'NR>1 {print $4}' "$OUT/results.jtl" | sort | uniq -c | sort -rn

"$ROOT/loadtest/scripts/reconcile.sh" "$OUT"
"$ROOT/loadtest/scripts/verify.sh" | tee "$OUT/verify.txt"

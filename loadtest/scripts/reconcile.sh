#!/usr/bin/env bash
# Calls GET /api/v1/admin/reconciliation with the seeded admin token and saves the JSON.
# Usage: loadtest/scripts/reconcile.sh [output-dir]
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="${1:-$ROOT/loadtest/results}"
TOKEN="$(grep '^admin.token=' "$ROOT/loadtest/data/loadtest.properties" | cut -d= -f2-)"
mkdir -p "$OUT"
curl -sS -H "Authorization: Bearer $TOKEN" "http://${HOST:-localhost}:${PORT:-8080}/api/v1/admin/reconciliation" \
     -o "$OUT/reconciliation.json"
if grep -q '"ok":true' "$OUT/reconciliation.json"; then
  echo ">> Reconciliation: OK (saved to $OUT/reconciliation.json)"
else
  echo ">> Reconciliation: MISMATCH, see $OUT/reconciliation.json"; exit 2
fi

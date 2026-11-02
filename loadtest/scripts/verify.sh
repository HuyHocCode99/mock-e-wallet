#!/usr/bin/env bash
# Correctness checks straight from PostgreSQL (independent of the app's own reconciliation).
# Reads DB credentials from .env and seeded ids from loadtest/data/ids.properties.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
set -a; . "$ROOT/.env"; set +a
DB="${LOADTEST_DB:-mock_ewallet_loadtest}"
declare -A ID
while IFS='=' read -r k v; do ID[$k]="$v"; done < "$ROOT/loadtest/data/ids.properties"
PGPASSWORD="$DB_PASS" psql -h "${PGHOST:-localhost}" -U "$DB_USER" -d "$DB" \
  -v hot="${ID[hot_user_id]}" -v drain="${ID[drain_user_id]}" -v dup="${ID[dup_user_id]}" \
  -f "$ROOT/loadtest/scripts/verify.sql"

#!/usr/bin/env bash
# Applies migrations to a fresh database per test file and runs it. Usage: db-tests/run.sh [port]
set -uo pipefail
PORT="${1:-5433}"; ROOT="$(cd "$(dirname "$0")/.." && pwd)"; MIG="$ROOT/millos-app/src/main/resources/db/migration"
PSQL="psql -h localhost -p $PORT -U postgres -v ON_ERROR_STOP=1 -q -X"
pass=0; fail=0
for T in "$ROOT"/db-tests/[1-9]*.sql; do
  DB="t_$(basename "$T" .sql)"
  $PSQL -d postgres -c "DROP DATABASE IF EXISTS $DB" -c "CREATE DATABASE $DB" >/dev/null
  for M in $(ls "$MIG"/V*.sql 2>/dev/null | sort -V); do $PSQL -d "$DB" -f "$M" >/dev/null 2>/tmp/mig.err || { echo "  MIGRATION FAILED $(basename $M): $(head -3 /tmp/mig.err)"; }; done
  if OUT=$( (cat "$ROOT/db-tests/00_helpers.sql" "$T") | $PSQL -d "$DB" 2>&1 ); then echo "  PASS $(basename $T)"; pass=$((pass+1)); else echo "  FAIL $(basename $T): $(echo "$OUT" | grep -m1 -E 'ERROR|ASSERTION')"; fail=$((fail+1)); fi
done
echo "DB tests: $((pass+fail))  passed: $pass  failed: $fail"; [ $fail = 0 ]

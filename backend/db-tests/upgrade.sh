#!/usr/bin/env bash
# Upgrade tests: for each db-tests/upgrade/V<n>/, migrate to the version before V<n>, load before.sql (data as a mill has
# it), apply V<n>, then run after.sql. Proves a migration works on existing data, not just on an empty database.
# Usage: bash backend/db-tests/upgrade.sh [port]   (needs psql and PGPASSWORD for postgres)
set -euo pipefail
PORT="${1:-5432}"; HERE="$(cd "$(dirname "$0")" && pwd)"; MIG="$HERE/../millos-app/src/main/resources/db/migration"
P=(psql -h localhost -p "$PORT" -U postgres -v ON_ERROR_STOP=1 -q -X)
pass=0; fail=0
for dir in "$HERE"/upgrade/V*/; do
  v=$(basename "$dir"); n=${v#V}; db="millos_upgrade_$n"
  "${P[@]}" -d postgres -c "drop database if exists $db" -c "create database $db" >/dev/null
  ok=true
  for m in $(ls "$MIG"/V*.sql | sort -V); do
    mv=$(basename "$m" | sed -E 's/^V([0-9]+)__.*/\1/'); [ "$mv" -ge "$n" ] && continue
    "${P[@]}" -d "$db" -f "$m" >/dev/null || { ok=false; break; }
  done
  $ok && "${P[@]}" -d "$db" -f "$dir/before.sql" >/dev/null || ok=false
  $ok && "${P[@]}" -d "$db" -f "$MIG/$(ls "$MIG" | grep "^${v}__")" >/dev/null || ok=false
  if $ok && out=$("${P[@]}" -d "$db" -c "CREATE FUNCTION pg_temp.check(ok boolean, what text) RETURNS void LANGUAGE plpgsql AS \$\$ BEGIN IF NOT ok THEN RAISE EXCEPTION 'ASSERTION FAILED: %', what; END IF; END \$\$;" -f "$dir/after.sql" 2>&1); then
    echo "  PASS upgrade to $v"; pass=$((pass+1))
  else echo "  FAIL upgrade to $v: ${out:-migration failed}" | head -3; fail=$((fail+1)); fi
  "${P[@]}" -d postgres -c "drop database $db" >/dev/null
done
echo "Upgrade tests: $((pass+fail))  passed: $pass  failed: $fail"; [ "$fail" -eq 0 ]

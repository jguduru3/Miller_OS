#!/usr/bin/env bash
# Live upgrade rehearsal: rebuild the database as released at 6c43b12 (with its data), apply every migration of this
# release on top, and check that nothing broke: every migration applies, no rows lost, audit chains and the integrity
# report clean, and mills that weighed unsigned before the upgrade still can.
# Usage: bash backend/tools/live-upgrade-rehearsal.sh [port]
set -euo pipefail
PORT="${1:-5432}"; HERE="$(cd "$(dirname "$0")" && pwd)"; BASE="$HERE/../db-tests/upgrade/baseline-6c43b12"; MIG="$HERE/../millos-app/src/main/resources/db/migration"
P=(psql -h localhost -p "$PORT" -U postgres -v ON_ERROR_STOP=1 -q -X); DB=millos_live_rehearsal
fail() { echo "LIVE UPGRADE REHEARSAL FAILED: $*"; exit 1; }
"${P[@]}" -d postgres -c "drop database if exists $DB" -c "create database $DB" >/dev/null
for f in $(ls "$BASE"/V*.sql | sort -V); do "${P[@]}" -d "$DB" -f "$f" >/dev/null || fail "baseline $(basename "$f")"; done
TABLES="tenant plant gate_token weighment purchase_bill stock_ledger production_lot lot_output qc_test cmr_agreement cmr_ack audit_log party"
declare -A before; for t in $TABLES; do before[$t]=$("${P[@]}" -d "$DB" -Atc "select count(*) from $t"); done
echo "  baseline: $("${P[@]}" -d "$DB" -Atc "select count(*) from tenant") mills, ${before[gate_token]} tokens, ${before[stock_ledger]} stock rows, ${before[audit_log]} audit entries"
for m in $(ls "$MIG"/V*.sql | sort -V); do
  v=$(basename "$m" | sed -E 's/^V([0-9]+)__.*/\1/'); [ "$v" -le 8 ] && continue
  "${P[@]}" -d "$DB" -f "$m" >/dev/null 2>/tmp/rehearsal.err || fail "$(basename "$m"): $(head -2 /tmp/rehearsal.err)"
done
echo "  applied V9 to V$(ls "$MIG" | sed -nE 's/^V([0-9]+)__.*/\1/p' | sort -n | tail -1)"
for t in $TABLES; do a=$("${P[@]}" -d "$DB" -Atc "select count(*) from $t"); [ "$a" -ge "${before[$t]}" ] || fail "$t: ${before[$t]} rows before, $a after"; done
echo "  no rows lost (${TABLES// /, })"
problems=$("${P[@]}" -d "$DB" -Atc "set role millos_platform; select check_name || ': ' || detail from ops_integrity_report()")
[ -z "$problems" ] || fail "integrity after upgrade: $problems"
echo "  integrity report clean (audit chains, row-level security, stock, settlements, CMR)"
for t in $("${P[@]}" -d "$DB" -Atc "select t.id from tenant t where exists (select 1 from gate_token g where g.tenant_id = t.id and g.stage = 'GROSS_WEIGHT')"); do
  tok=$("${P[@]}" -d "$DB" -Atc "select id from gate_token where tenant_id = '$t' and stage = 'GROSS_WEIGHT' limit 1")
  "${P[@]}" -d "$DB" -c "begin; set local role millos_app; select set_config('app.tenant_id','$t',true); insert into weighment(tenant_id, token_id, kind, kg, stable, manual, device_id) values ('$t','$tok','GROSS',31000,true,false,'WB-1'); rollback;" >/dev/null 2>/tmp/rehearsal.err \
    || fail "mill $t can no longer weigh as before the upgrade: $(grep -o 'ERROR.*' /tmp/rehearsal.err)"
done
echo "  mills that weighed unsigned before still can (until the owner switches signing on)"
"${P[@]}" -d postgres -c "drop database $DB" >/dev/null
echo "LIVE UPGRADE REHEARSAL PASSED"

#!/usr/bin/env bash
# Read-only preflight for upgrading a live MillOS database to this release. Run it against production (or a fresh clone)
# BEFORE deploying. It changes nothing. It reports:
#   BLOCKERS  data that would make a migration fail and halt the deploy; fix these first.
#   CHANGES   what each mill will notice after the upgrade; tell the mills.
# Usage: PGPASSWORD=... bash backend/tools/preflight-live-upgrade.sh "host=... port=... dbname=millos user=..."
# Exit code 1 if there are blockers.
set -uo pipefail
CONN="${1:?connection string, e.g. \"host=127.0.0.1 port=6543 dbname=millos user=postgres\"}"
q() { psql "$CONN" -X -At -v ON_ERROR_STOP=1 -c "$1" 2>/dev/null; }
has() { [ "$(q "select to_regclass('$1') is not null")" = "t" ]; }
blockers=0
section() { echo; echo "== $1"; }
report() { local title="$1" sql="$2" kind="$3" out; out=$(q "$sql"); if [ -n "$out" ]; then echo "  $kind: $title"; echo "$out" | sed 's/^/      /'; [ "$kind" = BLOCKER ] && blockers=$((blockers+1)); else echo "  ok: $title"; fi; }

section "Where this database is"
if has flyway_schema_history; then echo "  schema at V$(q "select max(version::int) from flyway_schema_history where success and version ~ '^[0-9]+\$' and version::int < 1000")"; else echo "  no Flyway history table"; fi
echo "  mills: $(q "select count(*) from tenant")"

section "Blockers (fix before deploying)"
if ! has app_user_email_once 2>/dev/null; then
  report "two users with the same email in one mill (V15 adds 'one user per email per mill')" \
    "select t.code || ': ' || u.email || ' x' || count(*) from app_user u join tenant t on t.id = u.tenant_id where u.email is not null group by t.code, u.email having count(*) > 1" BLOCKER
  report "role names V15 does not know (it allows only the roles listed in UserAdmin)" \
    "select t.code || ': ' || r.role || ' x' || count(*) from user_role r join tenant t on t.id = r.tenant_id
     where r.role not in ('OWNER','MILL_MANAGER','GATE_WATCHMAN','WEIGHBRIDGE_OPERATOR','QC_MANAGER','PURCHASE_MANAGER','PRODUCTION_MANAGER','STORE_MANAGER','SALES','ACCOUNTANT','CA','MAINTENANCE','PLATFORM_ADMIN')
     group by t.code, r.role" BLOCKER
else echo "  ok: V15 already applied"; fi

section "Changes the mills will notice"
if has device_secret; then keyed="exists (select 1 from device_secret s where s.tenant_id = t.id)"; else keyed="false"; fi
report "mills with no weighbridge key: they keep weighing unsigned (V21); switch signing on in Mill settings after installing gateways" \
  "select t.code || ' ' || t.name from tenant t where not ($keyed)" CHANGE
report "mills whose users list has no active owner: role changes are refused until an owner is added" \
  "select t.code from tenant t where exists (select 1 from app_user u where u.tenant_id = t.id)
     and not exists (select 1 from user_role r join app_user u on u.id = r.user_id where r.tenant_id = t.id and r.role = 'OWNER' and u.active)" CHANGE
report "users with no role: they will see the 'No access' screen" \
  "select t.code || ': ' || coalesce(u.email, u.display_name) from app_user u join tenant t on t.id = u.tenant_id where u.active and not exists (select 1 from user_role r where r.user_id = u.id)" CHANGE
report "stock below zero: further issues from these are refused until a stock count corrects them" \
  "select t.code || ': ' || s.item || ' at ' || s.location || ' = ' || round(sum(s.qty_mt), 3) || ' MT' from stock_ledger s join tenant t on t.id = s.tenant_id
     group by t.code, s.item, s.location having sum(s.qty_mt) < 0" CHANGE
report "milling lots with output but no QC test: their rice cannot be dispatched until tested" \
  "select t.code || ': ' || l.lot_no from production_lot l join tenant t on t.id = l.tenant_id
     where l.kind = 'MILLING' and exists (select 1 from lot_output o where o.lot_id = l.id and o.fraction = 'HEAD_RICE' and o.kg > 0)
       and not exists (select 1 from qc_test q where q.lot_id = l.id) limit 50" CHANGE
report "CMR trucks in the yard: they finish as before; new CMR trucks need an agreement (enter agreements before the next CMR truck)" \
  "select t.code || ': token ' || g.token_no from gate_token g join tenant t on t.id = g.tenant_id where g.purchase_type = 'CMR' and g.stage not in ('EXITED','REJECTED')" CHANGE
report "CMR agreements written as something other than RAW or BOILED: renamed by V17 (Parboiled -> BOILED)" \
  "select t.code || ': ' || a.season || ' ' || a.rice_type from cmr_agreement a join tenant t on t.id = a.tenant_id where a.rice_type not in ('RAW','BOILED')" CHANGE

echo
if [ "$blockers" -gt 0 ]; then echo "PREFLIGHT: $blockers blocker(s). Fix them before deploying; the deploy would halt on them."; exit 1; fi
echo "PREFLIGHT: no blockers. Read the changes above, tell the mills, then deploy."

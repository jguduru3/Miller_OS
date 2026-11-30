#!/usr/bin/env bash
# Restore drill: proves a backup can be restored and is sound, and times it.
#   bash restore-drill.sh --from-db millos [port]     # take a fresh dump of a database, then restore it (local / staging)
#   bash restore-drill.sh --dump backup.dump [port]   # restore a pg_dump custom-format file
#   bash restore-drill.sh --dump export.sql [port]    # restore a Cloud SQL export (plain SQL)
# Restores into a scratch database (millos_restore_drill), then checks: schema at the latest migration in this repository,
# the integrity report clean (audit chains, row-level security, stock, settlements, CMR, outbox), and, with --from-db,
# row counts equal to the source. Needs psql/pg_dump/pg_restore, PGPASSWORD for postgres, and the millos_* roles present.
set -euo pipefail
MODE="${1:?--from-db NAME or --dump FILE}"; SRC="${2:?name or file}"; PORT="${3:-5432}"
HERE="$(cd "$(dirname "$0")" && pwd)"; MIG="$HERE/../millos-app/src/main/resources/db/migration"
P=(psql -h localhost -p "$PORT" -U postgres -v ON_ERROR_STOP=1 -q -X)
DRILL=millos_restore_drill; WORK="$(mktemp -d)"; trap 'rm -rf "$WORK"' EXIT
fail() {
  echo "RESTORE DRILL FAILED: $*"
  # In GitHub Actions, also as an annotation: readable on the job page without signing in.
  if [ -n "${GITHUB_ACTIONS:-}" ]; then
    msg="$*"; [ -s "${WORK:-/nonexistent}/err.txt" ] && msg="$msg | $(tail -c 600 "$WORK/err.txt")"
    echo "::error title=Restore drill::$(printf '%s' "$msg" | tr '\n' ' ' | cut -c1-900)"
  fi
  exit 1
}
start=$(date +%s)

# Use the client tools of the server's major version when installed (runners carry several); a newer pg_dump writes
# settings an older server does not know (e.g. transaction_timeout from 17), which pg_restore would then refuse.
SERVER_MAJOR=$("${P[@]}" -d postgres -Atc "show server_version_num" | cut -c1-2)
[ -x "/usr/lib/postgresql/$SERVER_MAJOR/bin/pg_dump" ] && export PATH="/usr/lib/postgresql/$SERVER_MAJOR/bin:$PATH"
CLIENT_MAJOR=$(pg_dump --version | grep -oE '[0-9]+' | head -1)

if [ "$MODE" = "--from-db" ]; then
  echo "  pg_dump $(pg_dump --version | awk '{print $NF}'), server $("${P[@]}" -d postgres -Atc 'show server_version')"
  pg_dump -h localhost -p "$PORT" -U postgres -Fc -f "$WORK/source.dump" "$SRC" 2>"$WORK/err.txt" || fail "could not dump $SRC"
  DUMP="$WORK/source.dump"; echo "  dumped $SRC ($(du -h "$DUMP" | cut -f1))"
else DUMP="$SRC"; [ -f "$DUMP" ] || fail "no such file $DUMP"; fi

"${P[@]}" -d postgres -c "drop database if exists $DRILL" -c "create database $DRILL" >/dev/null
case "$DUMP" in
  *.sql) "${P[@]}" -d "$DRILL" -f "$DUMP" >/dev/null 2>"$WORK/err.txt" || fail "restoring the SQL export failed" ;;
  *) if [ "$CLIENT_MAJOR" -gt "$SERVER_MAJOR" ]; then
       # Client newer than the server and no matching one installed: restore as SQL without the settings this server lacks.
       echo "  pg_restore $CLIENT_MAJOR is newer than the server ($SERVER_MAJOR): restoring as SQL"
       pg_restore --no-owner -f - "$DUMP" 2>"$WORK/err.txt" | while IFS= read -r line; do
         case "$line" in "SET "*) setting=${line#SET }; setting=${setting%% *}
           if [ "$("${P[@]}" -d postgres -Atc "select count(*) from pg_settings where name = '$setting'")" = "0" ]; then echo "  skipped: $line" >&2; continue; fi;; esac
         printf '%s\n' "$line"
       done | "${P[@]}" -d "$DRILL" >/dev/null 2>>"$WORK/err.txt" || fail "restoring (as SQL) failed"
     else
       pg_restore -h localhost -p "$PORT" -U postgres -d "$DRILL" --no-owner --exit-on-error "$DUMP" 2>"$WORK/err.txt" || fail "pg_restore failed"
     fi ;;
esac
restored=$(date +%s); echo "  restored in $((restored - start)) s"

latest=$(ls "$MIG" | sed -nE 's/^V([0-9]+)__.*/\1/p' | sort -n | tail -1)
if [ "$("${P[@]}" -d "$DRILL" -Atc "select to_regclass('flyway_schema_history') is not null")" = "t" ]; then
  have=$("${P[@]}" -d "$DRILL" -Atc "select max(version::int) from flyway_schema_history where success and version ~ '^[0-9]+$' and version::int < 1000")
  [ "$have" = "$latest" ] || fail "backup is at schema V$have, this release expects V$latest (restore with the matching release, or migrate first)"
  echo "  schema at V$have (latest)"
else
  "${P[@]}" -d "$DRILL" -Atc "select to_regprocedure('ops_integrity_report()') is not null" | grep -q t || fail "backup predates the integrity report (V18); restore with an older release"
  echo "  schema built without Flyway history (test database); objects up to V18 present"
fi

problems=$("${P[@]}" -d "$DRILL" -Atc "set role millos_platform; select check_name || ': ' || detail from ops_integrity_report()")
[ -z "$problems" ] || fail "integrity problems in the restored data:
$problems"
echo "  integrity report clean"

if [ "$MODE" = "--from-db" ]; then
  for t in tenant plant app_user gate_token weighment purchase_bill stock_ledger production_lot qc_test sales_order dispatch receipt payment cmr_agreement cmr_ack audit_log; do
    a=$("${P[@]}" -d "$SRC" -Atc "select count(*) from $t"); b=$("${P[@]}" -d "$DRILL" -Atc "select count(*) from $t")
    [ "$a" = "$b" ] || fail "$t: $a rows in the source, $b restored"
  done
  echo "  row counts match the source (16 tables)"
fi
"${P[@]}" -d postgres -c "drop database $DRILL" >/dev/null
echo "RESTORE DRILL PASSED in $(( $(date +%s) - start )) s"

#!/usr/bin/env bash
# Compiles the real services, their controllers and the API error mapping against small Spring/Jackson stand-ins and runs the scenarios against
# a freshly migrated PostgreSQL. Usage: tools/service-harness/run.sh [port] [gate|production|qc|inventory ...]
# Needs: JDK 21, psql, PGPASSWORD for postgres, roles millos_app/millos_platform with password 'millos' (backend/dev/init-roles.sql),
# and the PostgreSQL JDBC driver (downloaded once from the pgjdbc GitHub release).
set -euo pipefail
PORT="${1:-5432}"; shift || true
HERE="$(cd "$(dirname "$0")" && pwd)"; ROOT="$(cd "$HERE/../.." && pwd)"; OUT="$ROOT/target-sandbox/harness"
JAR="$ROOT/target-sandbox/postgresql-42.7.4.jar"
mkdir -p "$OUT"; [ -s "$JAR" ] || curl -sfL -o "$JAR" https://github.com/pgjdbc/pgjdbc/releases/download/REL42.7.4/postgresql-42.7.4.jar
PSQL="psql -h localhost -p $PORT -U postgres -v ON_ERROR_STOP=1 -q -X"
$PSQL -d postgres -c "DROP DATABASE IF EXISTS millos_harness" -c "CREATE DATABASE millos_harness" >/dev/null
for M in $(ls "$ROOT"/millos-app/src/main/resources/db/migration/V*.sql | sort -V); do $PSQL -d millos_harness -f "$M" >/dev/null; done
APP="$ROOT/millos-app/src/main/java/in/millos/app"
rm -rf "$OUT/classes"; mkdir -p "$OUT/classes"
javac -nowarn -d "$OUT/classes" -cp "$JAR" $(find "$HERE/stubs" "$HERE/scenarios" "$ROOT/millos-domain/src/main/java" -name '*.java') \
  "$APP/tenancy/TenantContext.java" "$APP/audit/AuditService.java" "$APP/audit/AuditViewService.java" "$APP/audit/AuditController.java" "$APP"/gate/*.java "$APP"/device/*.java "$APP"/production/*.java "$APP"/qc/*.java \
  "$APP"/stock/*.java "$APP"/sales/*.java "$APP"/accounts/*.java "$APP"/admin/*.java "$APP"/reports/*.java "$APP"/cmr/*.java "$APP"/maintenance/*.java "$APP"/energy/*.java "$APP"/labour/*.java "$APP"/gst/*.java "$APP"/importer/*.java "$APP"/branding/*.java "$APP"/items/*.java "$APP"/attachments/*.java "$APP"/messaging/*.java "$APP"/analytics/*.java "$APP"/ledger/*.java "$APP"/production/PlanService.java "$APP"/production/PlanController.java "$APP"/platform/PlatformService.java "$APP"/ops/EventSink.java "$APP"/ops/LogEventSink.java "$APP"/ops/OutboxRelay.java "$APP"/ops/NightlyOps.java "$APP"/ops/StartupGuard.java "$APP/security/UserDirectory.java" "$APP/web/ApiExceptionHandler.java" 2>&1 | grep -v '^Note' || true
java -Dstdout.encoding=UTF-8 -cp "$OUT/classes:$JAR" in.millos.app.Harness "jdbc:postgresql://localhost:$PORT/millos_harness" "${MILLOS_ROLE_PASSWORD:-millos}" "${PGPASSWORD:-postgres}" "$@"

#!/usr/bin/env bash
# Proves the live-upgrade preflight: on the released baseline it finds no blockers; with a duplicate email and an unknown
# role planted (what makes V15 fail) it reports both and exits 1.
set -euo pipefail
PORT="${1:-5432}"; HERE="$(cd "$(dirname "$0")" && pwd)"; BASE="$HERE/upgrade/baseline-6c43b12"
P=(psql -h localhost -p "$PORT" -U postgres -v ON_ERROR_STOP=1 -q -X); DB=millos_preflight_test; CONN="host=localhost port=$PORT dbname=$DB user=postgres"
"${P[@]}" -d postgres -c "drop database if exists $DB" -c "create database $DB" >/dev/null
for f in $(ls "$BASE"/V*.sql | sort -V); do "${P[@]}" -d "$DB" -f "$f" >/dev/null; done
bash "$HERE/../tools/preflight-live-upgrade.sh" "$CONN" >/dev/null || { echo "  FAIL preflight reported blockers on the clean baseline"; exit 1; }
echo "  PASS clean baseline: no blockers"
T=d0000000-0000-4000-8000-000000000001
"${P[@]}" -d "$DB" -c "INSERT INTO app_user(id, tenant_id, idp_subject, email, display_name) VALUES
  ('b0000000-0000-0000-0000-000000000001','$T','s1','raju@mill.in','Raju'), ('b0000000-0000-0000-0000-000000000002','$T','s2','raju@mill.in','Raju 2');
  INSERT INTO user_role(tenant_id, user_id, role) VALUES ('$T','b0000000-0000-0000-0000-000000000001','ADMIN');" >/dev/null
out=$(bash "$HERE/../tools/preflight-live-upgrade.sh" "$CONN" || true)
echo "$out" | grep -q "BLOCKER: two users with the same email" && echo "$out" | grep -q "BLOCKER: role names V15 does not know" && echo "$out" | grep -q "2 blocker(s)" \
  || { echo "  FAIL preflight missed a planted blocker"; echo "$out"; exit 1; }
echo "  PASS duplicate email and unknown role reported as blockers"
"${P[@]}" -d postgres -c "drop database $DB" >/dev/null
echo "Preflight tests: 2  passed: 2  failed: 0"

# Releasing modules 1–12 to a live MillOS

This release takes a database at the 6c43b12 release (migrations up to V8) to V21, and adds the screens and rules of
modules 1–12. It has been rehearsed on a copy of the 6c43b12 database with its data (`backend/tools/live-upgrade-rehearsal.sh`,
also run by CI): every migration applies, no rows are lost, the integrity report is clean, and mills keep weighing as they
do today. Your production data can still differ from that copy, which is what the preflight is for.

## 1. Before merging (a day ahead)

1. **Protect the deploy.** GitHub → Settings → Environments → `production` → Required reviewers: at least one person. The
   deploy then waits for approval instead of starting the moment CI passes.
2. **Run the preflight against production** (read-only; through the Cloud SQL proxy, or on a fresh clone):
   ```
   gcloud sql instances clone millos-pg-prod millos-pg-preflight      # optional: work on a clone
   PGPASSWORD=... bash backend/tools/preflight-live-upgrade.sh "host=127.0.0.1 port=6543 dbname=millos user=postgres"
   ```
   - **Blockers** would halt the deploy at V15. Fix each in production before merging:
     - *two users with the same email in one mill*: keep one user record, switch the other off or give it its own email;
     - *unknown role names*: rename them to a role in the list (for example `ADMIN` → `OWNER` or `MILL_MANAGER`).
   - **Changes** are what mills will notice; send them to each mill (section 4).
3. **Staging first.** Clone production into staging, deploy this branch there, and do one gate entry, one weighment, one
   production lot and one dispatch. Run `backend/tools/restore-drill.sh` against the staging database.
4. **Note the time** just before the production deploy (UTC). It is your point-in-time recovery target if anything goes wrong.

## 2. The deploy

1. Merge to `main`. CI runs, including the live upgrade rehearsal, the preflight test and the previous-API check. If
   production does not run 6c43b12, run `bash backend/tools/previous-api-compat.sh <commit production runs>` first.
   After approval, the pipeline:
   - deploys the **worker**, which runs migrations V9–V21 on production (each took under a second on the rehearsal data;
     larger tables take longer, but nothing in them rewrites large tables);
   - deploys the **API as a 10% canary**. The frontend is **not** published yet.
2. **Avoid CMR truck entry while the canary runs.** The previous API cannot open CMR trucks on the new schema (they now
   need an agreement); everything else works on both versions. Weighing, purchase, production and stock work as before.
3. Watch for 30 minutes: 5xx and latency alerts, the worker's log for Flyway and `millos.integrity`.
4. **Promote:** Actions → Deploy (GCP) → Run workflow, `canary_percent = 100`. The API takes all traffic and the frontend
   is published. Users see the new screens on their next page load.

## 3. If something goes wrong

- **API problem:** route traffic back to the previous revision: `gcloud run services update-traffic millos-api --to-revisions=<previous>=100`.
  The previous API runs on the new schema: all 55 of its SQL statements prepare against V21 (`backend/tools/previous-api-compat.sh`,
  run by CI). The one behaviour it loses is opening CMR trucks, which now need an agreement.
- **Do not delete the frontend files**: re-run the previous release's web deploy instead.
- **Data problem:** the migrations only move forward. Recover with a point-in-time clone at the time noted in 1.4
  (docs/runbook-gcp.md, section 3.2), never by hand-reversing a migration.

## 4. What each mill must do after the upgrade

Each mill's owner, with the go-live checklist in docs/runbook-gcp.md:

| Area | What changes | What to do |
|---|---|---|
| Users | Once a mill has a users list, roles come from it; people not on it see "No access" | Owner checks Users & roles; invites anyone missing, in one sitting |
| Weighbridges | Mills without weighbridge keys keep weighing unsigned (set by V21, visible in Mill settings) | Register weighbridges, install keys on the edge gateways, then switch "Accept only signed weighbridge readings" on |
| CMR | New CMR trucks need an agreement; trucks already in the yard finish as before; "Parboiled" agreements are now "BOILED" | Enter the season's agreements, with paddy already received, before the next CMR truck |
| Production and QC | Rice from a lot never QC-tested cannot be dispatched | Test the lots the preflight listed |
| Stock | Stock below zero blocks further issues from it | Count those locations (Inventory → Count) |
| Settings | New mill settings with defaults (purchase, approval limits, energy tariff) | Owner reviews Mill settings |
| Maintenance, Energy | New screens | Register machines with the boiler and weighbridge certificates; register meters with the multiplying factor |
| Languages | About 600 new screen texts in ten languages are machine-prepared | Have a native speaker review the mill's language |

## 5. What has not been verified outside CI

- The Spring integration tests of modules 1–12 run only in GitHub CI. Merge only when CI is green.
- Terraform changes (backup bucket, alerts) were checked for syntax only: `terraform plan` in staging before applying.
- Restoring a real Cloud SQL export has not been exercised (runbook section 3.4).

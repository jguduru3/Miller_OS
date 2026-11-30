# MillOS on Google Cloud: deployment and operations runbook

Sections named in alert texts are marked **(alert)**. Commands assume `PROJECT`, `REGION` (asia-south1) and the
instance `millos-pg-prod`; replace them for staging.

## 1. First deployment

1. **Project and state.** One project per environment (`millos-staging`, `millos-prod`) and a GCS bucket for Terraform state.
2. **Infrastructure.** `cd infra/terraform && terraform init -backend-config="bucket=<state>" -backend-config="prefix=millos/prod" && terraform apply -var-file=prod.tfvars`.
   This creates the database (two zones, automatic failover), Cloud SQL backups and point-in-time recovery, the off-region
   export bucket and its nightly job, Cloud Run API and worker, the load balancer with WAF, Pub/Sub and BigQuery, and every alert below.
3. **Image.** Push to `main` to trigger Cloud Build: tests, build, push, deploy worker, deploy API as a 10% canary.
   Promote with `gcloud run services update-traffic millos-api --to-latest` after checking the canary (section 7).
4. **Migrations.** The worker runs Flyway on start as `millos_owner` (password in Secret Manager). The API never migrates.
5. **Database roles for the service identities (once):**
   ```sql
   GRANT millos_app TO "millos-api@<project>.iam";
   GRANT millos_platform TO "millos-worker@<project>.iam";
   ```
6. **Identity Platform.** Multi-tenancy on; a blocking function sets the custom claims `millos_tenant` and `millos_roles` at
   sign-in. Once a mill invites its first user, roles come from the mill's own user list instead (README, Users).
7. **Worker settings.** `OUTBOX_RELAY=true` and `OPS_NIGHTLY=true` are set by Terraform on the worker only. The API must not
   have them.
8. **First restore drill** (section 3.4) before the first mill goes live, and the go-live checklist (section 9).

The application refuses to start on Cloud Run with the `local` profile (developer sign-in and demo data) or without the
`gcp` profile; the error names the problem.

## 2. What runs every night (Asia/Kolkata)

| Time | What | Where | If it fails |
|---|---|---|---|
| 02:00 | Cloud SQL backup (30 kept) | Cloud SQL | Cloud SQL retries; PITR still covers the gap |
| 02:30 | Next two months' partitions; integrity report; retention | worker (`NightlyOps`), one worker only | alerts "integrity check found a problem" / "did not run" |
| 03:30 | Full export to the off-region bucket (`asia-south2`) | Cloud Scheduler → Cloud SQL | alert "nightly off-region export failed" |
| continuous | Outbox relay: database events to Pub/Sub, oldest first | worker (`OutboxRelay`) | alert "events not reaching Pub/Sub"; events wait, nothing is lost |

## 3. Backups and recovery **(alert: Backups)**

### 3.1 What protects against what

| Disaster | Protection | Data lost (RPO) | Time to recover (RTO, target) |
|---|---|---|---|
| A zone fails | standby in a second zone, automatic failover | none | a few minutes, automatic |
| A bad release or a wrong bulk change | point-in-time recovery, any second in the last 7 days | none up to the chosen second | 30–90 minutes (clone, check, switch) |
| Instance deleted, region lost, project compromised | nightly export in another region, 35 days of versions, soft delete | up to 24 hours | half a day (new instance, import, switch) |

The recovery times are targets. Measure them in the quarterly drill and write the result in section 3.5.

### 3.2 Point-in-time recovery (the usual case)

1. Find the last good moment (UTC) from the audit log or the report of the problem.
2. Clone; never restore over the running instance:
   ```
   gcloud sql instances clone millos-pg-prod millos-pg-pitr --point-in-time='2026-11-30T05:42:00Z'
   ```
3. Check the clone: connect as `millos_platform` and run `select * from ops_integrity_report();` (no rows means sound), then
   compare the records the mill reported against the clone.
4. Either copy the specific rows back (small mistakes), or point the services at the clone: change `DB_URL` in `run.tf` to
   the clone's connection name, `terraform apply`, and keep the old instance until the mill confirms.

### 3.3 From the off-region export (region or project lost)

1. Create an instance in another region with the same Terraform (`-var region=asia-south2`), or by hand with POSTGRES_16.
2. Create the roles first: `psql -f backend/dev/init-roles.sql` (with production passwords, or IAM users as in section 1.5).
3. Import the last good version:
   ```
   gsutil ls -a gs://PROJECT-millos-db-exports/millos-nightly.sql.gz     # every kept version, newest last
   gcloud sql import sql NEW_INSTANCE gs://PROJECT-millos-db-exports/millos-nightly.sql.gz#<generation> --database=millos
   ```
4. Run the integrity report (as in 3.2) before any mill uses it. Then deploy the services against the new instance.

### 3.4 Restore drill (quarterly, and before go-live)

`backend/tools/restore-drill.sh` restores a backup into a scratch database and checks that the schema is at this release's
latest migration and that the integrity report is clean (and, from a live database, that row counts match). CI runs it on
every build against the test data. For production:

```
gcloud sql instances clone millos-pg-prod millos-pg-drill               # from the latest state
# connect through the Cloud SQL proxy on localhost:6543, then:
pg_dump -h localhost -p 6543 -U postgres -Fc -f drill.dump millos
bash backend/tools/restore-drill.sh --dump drill.dump 5432              # into a local PostgreSQL 16 with the millos_* roles
gcloud sql instances delete millos-pg-drill
```
Also restore last night's off-region export at least twice a year. A Cloud SQL export contains grants to Cloud SQL's own
roles; on a plain PostgreSQL create `cloudsqlsuperuser` (NOLOGIN) first, or import it into a scratch Cloud SQL instance.
This path has not yet been exercised against a real export: do it in staging before relying on it.

### 3.5 Drill record

| Date | Backup used | Restore time | Integrity | By |
|---|---|---|---|---|
| | | | | |

## 4. Alerts and what to do

**API 5xx above 1% / p95 latency above 800 ms.** Look at the newest revision first (`gcloud run revisions list --service millos-api`).
If it started with a release, roll back (section 7). Otherwise check Cloud SQL CPU and connections.

**API down (alert).** The readiness check includes the database: if Cloud SQL is down or unreachable the API reports not
ready. Check Cloud SQL status, then the API's logs for start-up errors (a start-up guard refusal names the cause).

**Database disk (alert).** Disk grows automatically; the alert means something is growing unexpectedly. Check the largest
tables (`select relname, pg_size_pretty(pg_total_relation_size(oid)) from pg_class order by pg_total_relation_size(oid) desc limit 10`).
A large `outbox_event` means the relay is stuck (below).

**Connections (alert).** API instances × pool size is near `max_connections` (400). Lower `api_max_instances` or the pool
size (`DB_APP_POOL`, default 8 per instance; the worker's `DB_PLATFORM_POOL`, default 4) before raising the database limit.

**Integrity check failed (alert).** The log line lists each problem with its mill. Do **not** edit data to make it pass.
- `audit_chain`: an audit entry was changed or removed outside the application. Treat it as a security incident: keep the
  database as it is, find the entry (`select audit_verify('<tenant>')` gives the first bad entry), compare with the
  point-in-time clone from before it, and tell the mill.
- `row_level_security`: a table can be read across mills. Run `select apply_tenant_rls();` as the migration owner at once,
  then find which change created the table without it.
- `negative_stock`, `invoice_over_settled`, `bill_over_paid`, `cmr_over_delivered`: a rule the database normally enforces
  was bypassed (usually a manual fix). Find the change in the audit log; correct it through the application, with a reason.
- `outbox_backlog`: see "events not reaching Pub/Sub".

**Integrity check did not run.** The worker was down or `OPS_NIGHTLY` is not set. Start the worker; the job also runs at the next 02:30.

**Nightly off-region export failed.** Run it by hand the same day:
`gcloud sql export sql millos-pg-prod gs://PROJECT-millos-db-exports/millos-nightly.sql.gz --database=millos`.

**Events not reaching Pub/Sub.** Events wait in `outbox_event` in order and are sent when Pub/Sub is reachable; nothing is
lost, but analytics and notifications are late. Check the worker's service account can publish to `millos-events`.
Consumers must use the `eventId` attribute: an event can arrive twice.

## 5. Data retention

| Data | Kept | Why |
|---|---|---|
| Purchase bills, sales invoices, receipts, payments, stock ledger, gate tokens and weighments, CMR notes, QC tests | never pruned by MillOS (at least 8 years) | CGST Act s.36 (72 months from the annual return due date), Income Tax records |
| Audit log | never pruned; never edited (hash chain) | evidence for every change |
| Sync receipts (offline desk commands) | kept | pruning would let an old offline command apply twice |
| Published outbox events | 30 days | copies are in Pub/Sub and BigQuery |
| AI prediction snapshots | 400 days | model monitoring needs a year |
| Database backups | 30 daily (Cloud SQL), 7 days point-in-time, 35 days of off-region exports | see section 3 |

Retention runs nightly (`retention_prune`), at most 50,000 rows per table per night. To see what it would remove:
`set role millos_platform; select * from retention_prune(true);`.

## 6. Partitions

`gate_event` and `stock_ledger` are partitioned by month. The nightly job creates the next two months ahead
(`ops_ensure_partitions`), each with the same row-level security as every other table. Rows before the first created month
stay in the default partition; that is expected.

## 7. Releases and rollback

For a release with migrations: preflight against production first, then the steps in docs/release-modules-1-12.md
(protected environment, staging, canary, then promotion with canary_percent 100, which also publishes the frontend).

- Migrations only move forward. Redeploying the previous image after a migration works only where the previous code still
  fits the new schema. Most migrations only add, so it does; where one does not, it is listed here:
  - **V17 (CMR):** the previous release cannot open CMR trucks (they now need an agreement). Everything else works.
  Migrations that change existing data have an upgrade test (`backend/db-tests/upgrade/`).
- Roll back the API: `gcloud run services update-traffic millos-api --to-revisions=<previous>=100`.
- Roll back data: point-in-time clone (section 3.2), never a manual reversal without an audit reason.
- After any release: watch 5xx and latency for 30 minutes, open a gate token and a dispatch in staging, and check the next
  morning's "millos.integrity status=OK" line.

## 8. Load test before major releases

`loadtest/k6-gate-flow.js` and `k6-tenant-isolation.js` on staging; release only if the k6 thresholds hold.

## 9. Go-live checklist for a mill

- [ ] Restore drill done on staging with this release; time written in 3.5.
- [ ] Alert emails reach a person who will act (send a test notification from Cloud Monitoring).
- [ ] Mill created; owner signs in; owner invites everyone who needs access in the same sitting (README, Users).
- [ ] Mill settings reviewed with the owner (moisture, bag weight, hamali, approval limits, compliance mode).
- [ ] Weighbridges registered; keys installed on the edge gateways; first signed reading seen on the Weighbridges screen.
- [ ] Machines registered, with upkeep schedules; the boiler's IBR certificate and the weighbridge's Legal Metrology stamping recorded with their validity.
- [ ] Energy meters registered with the multiplying factor from the DISCOM bill and an opening register; tariff, demand charge and contract demand entered in Mill settings.
- [ ] Labour: workers and gangs entered; the state's minimum wage, PF and ESI settings confirmed with the accountant and entered in Mill settings.
- [ ] Parties (farmers, brokers, customers with GSTIN) entered; opening stock entered per location.
- [ ] CMR agreements for the current season entered, with paddy already received, before the first CMR truck.
- [ ] Translations for the mill's language reviewed by a native speaker.
- [ ] One full day run in parallel with the mill's current books; totals compared before switching.

## Costs

Indicative, confirm with the GCP pricing calculator: Cloud SQL regional HA instance, two always-on Cloud Run API instances,
one worker, load balancer, BigQuery storage, Nearline storage for exports. The quote of about ₹10,000 per week should be
checked against a staging bill once real traffic is known.

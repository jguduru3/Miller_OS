# Deploying to Google Cloud

1. **Project and state.** Create a project per environment (`millos-staging`, `millos-prod`) and a GCS bucket for Terraform state.
2. **Infrastructure.** `cd infra/terraform && terraform init -backend-config="bucket=<state>" -backend-config="prefix=millos/prod" && terraform apply -var-file=prod.tfvars`.
3. **Image.** Push to `main` to trigger Cloud Build (`cloudbuild.yaml`): `mvn verify`, build, push, deploy worker, deploy API as a 10% canary. Promote with `gcloud run services update-traffic millos-api --to-latest`.
4. **Migrations.** The worker runs Flyway on start as `millos_owner` (password from Secret Manager). The API has Flyway disabled.
5. **Grant database roles to the service identities (once):**
   ```sql
   GRANT millos_app TO "millos-api@<project>.iam";
   GRANT millos_platform TO "millos-worker@<project>.iam";
   ```
6. **Identity Platform.** Enable multi-tenancy; add a blocking function that sets custom claims `millos_tenant` (tenant UUID) and `millos_roles` from `app_user`/`user_role` at sign-in.
7. **Partitions.** Cloud Scheduler monthly job: create next month's partitions for `gate_event` and `stock_ledger`.
8. **Load test staging** with `loadtest/k6-gate-flow.js` and `k6-tenant-isolation.js` before each major release. Gate on the k6 thresholds.
9. **Restore drill** quarterly: clone from PITR to a new instance, run `select tenant_id, audit_verify(tenant_id) from (select distinct tenant_id from audit_log) t` and the DB tests.

Cost drivers (indicative, confirm with the GCP pricing calculator): Cloud SQL regional HA instance, two always-on Cloud Run API instances, one worker instance, load balancer, BigQuery storage. The client-facing quote of about ₹10,000 per week should be checked against a staging bill once real traffic is known.

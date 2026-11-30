-- Per-tenant configuration (purchase rules, QC limits, CMR scheme rules) and CMR paddy received counter.
CREATE TABLE tenant_setting (tenant_id uuid NOT NULL REFERENCES tenant(id), key text NOT NULL, value jsonb NOT NULL,
  updated_at timestamptz NOT NULL DEFAULT now(), updated_by text NOT NULL, PRIMARY KEY (tenant_id, key));
ALTER TABLE cmr_agreement ADD COLUMN paddy_received_mt numeric(12,3) NOT NULL DEFAULT 0;
SELECT apply_tenant_rls();

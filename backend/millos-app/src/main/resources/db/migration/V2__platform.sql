-- SaaS platform: tenants (mills), plans, subscriptions, users, roles, devices, support consent.
CREATE TABLE plan (
  code text PRIMARY KEY, name text NOT NULL, price_per_year_inr numeric(12,2) NOT NULL CHECK (price_per_year_inr >= 0),
  max_plants int NOT NULL DEFAULT 1, modules text[] NOT NULL, created_at timestamptz NOT NULL DEFAULT now()
);
INSERT INTO plan(code, name, price_per_year_inr, max_plants, modules) VALUES
 ('START','Mill Start',36000,1,ARRAY['GATE','PURCHASE','INVENTORY','PRODUCTION','QC','SALES','ACCOUNTS','REPORTS','AUDIT']),
 ('CONTROL','Mill Control',72000,1,ARRAY['GATE','PURCHASE','INVENTORY','PRODUCTION','QC','SALES','ACCOUNTS','REPORTS','AUDIT','CMR','MAINTENANCE','ENERGY','LABOUR','LOSS','TALLY','WHATSAPP']),
 ('ENTERPRISE','Mill Enterprise',150000,99,ARRAY['*']);

CREATE TABLE tenant (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), code text NOT NULL UNIQUE, name text NOT NULL, gstin text,
  state_code text, status text NOT NULL DEFAULT 'TRIAL' CHECK (status IN ('TRIAL','ACTIVE','PAST_DUE','SUSPENDED','CLOSED')),
  plan_code text REFERENCES plan(code) DEFAULT 'CONTROL', created_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE tenant ENABLE ROW LEVEL SECURITY; ALTER TABLE tenant FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_self ON tenant USING (id = current_tenant());
CREATE POLICY platform_access ON tenant TO millos_platform USING (true) WITH CHECK (true);

CREATE TABLE subscription (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plan_code text NOT NULL REFERENCES plan(code),
  starts_on date NOT NULL, ends_on date NOT NULL, amount_inr numeric(12,2) NOT NULL, status text NOT NULL DEFAULT 'ACTIVE',
  created_at timestamptz NOT NULL DEFAULT now(), CHECK (ends_on > starts_on)
);
CREATE TABLE app_user (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), idp_subject text NOT NULL,
  email text, phone text, display_name text NOT NULL, active boolean NOT NULL DEFAULT true, created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tenant_id, idp_subject)
);
CREATE TABLE user_role (tenant_id uuid NOT NULL REFERENCES tenant(id), user_id uuid NOT NULL REFERENCES app_user(id), role text NOT NULL, PRIMARY KEY (tenant_id, user_id, role));
CREATE TABLE consent_grant (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), granted_by uuid NOT NULL REFERENCES app_user(id),
  support_user text NOT NULL, purpose text NOT NULL, expires_at timestamptz NOT NULL, created_at timestamptz NOT NULL DEFAULT now()
);
SELECT apply_tenant_rls();

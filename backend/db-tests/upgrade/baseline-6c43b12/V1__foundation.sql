-- MillOS foundation: extensions, application roles, tenant context and row-level security helper.
CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'millos_app') THEN
    CREATE ROLE millos_app LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;
  END IF;
  -- Used only by the platform-operator service and the outbox worker. Never by mill-facing APIs.
  -- Cross-tenant reach comes from an explicit policy (below), not BYPASSRLS, so Cloud SQL IAM users can hold it by membership.
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'millos_platform') THEN
    CREATE ROLE millos_platform LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;
  END IF;
END $$;

-- The tenant for the current transaction, set by the application with set_config('app.tenant_id', ..., true).
CREATE OR REPLACE FUNCTION current_tenant() RETURNS uuid LANGUAGE sql STABLE AS
$$ SELECT NULLIF(current_setting('app.tenant_id', true), '')::uuid $$;

-- Rows in append-only tables are facts; they are corrected by new entries, never edited.
CREATE OR REPLACE FUNCTION forbid_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'append-only table %: % is not allowed', TG_TABLE_NAME, TG_OP; END $$;

-- Enables and forces tenant isolation on every table that has a tenant_id column. Every migration calls this last.
CREATE OR REPLACE FUNCTION apply_tenant_rls() RETURNS void LANGUAGE plpgsql AS $$
DECLARE r record;
BEGIN
  FOR r IN SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
           JOIN information_schema.columns col ON col.table_schema = n.nspname AND col.table_name = c.relname AND col.column_name = 'tenant_id'
           WHERE n.nspname = 'public' AND c.relkind IN ('r','p') LOOP
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', r.relname);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', r.relname);
    IF NOT EXISTS (SELECT 1 FROM pg_policies WHERE schemaname = 'public' AND tablename = r.relname AND policyname = 'tenant_isolation') THEN
      EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', r.relname);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_policies WHERE schemaname = 'public' AND tablename = r.relname AND policyname = 'platform_access') THEN
      EXECUTE format('CREATE POLICY platform_access ON %I TO millos_platform USING (true) WITH CHECK (true)', r.relname);
    END IF;
  END LOOP;
  GRANT USAGE ON SCHEMA public TO millos_app, millos_platform;
  GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO millos_app, millos_platform;
  GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO millos_app, millos_platform;
END $$;

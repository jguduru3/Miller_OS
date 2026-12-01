-- Gate hardening: signed weighbridge readings, maker-checker approval of manual weights, approved cancellation,
-- and the quality values a bill was computed from.

-- 1. Secrets the application can use but never read. apply_tenant_rls() used to grant every table to the app roles;
--    it now skips tables listed in app_private_table, and their contents are reached only through SECURITY DEFINER functions.
CREATE TABLE app_private_table (name text PRIMARY KEY);
INSERT INTO app_private_table VALUES ('device_secret'), ('app_private_table');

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
  FOR r IN SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
           WHERE n.nspname = 'public' AND c.relkind IN ('r','p','v') AND c.relname NOT IN (SELECT name FROM app_private_table) LOOP
    EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON %I TO millos_app, millos_platform', r.relname);
  END LOOP;
  GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO millos_app, millos_platform;
  FOR r IN SELECT name FROM app_private_table LOOP
    IF to_regclass('public.' || quote_ident(r.name)) IS NOT NULL THEN
      EXECUTE format('REVOKE ALL ON %I FROM millos_app, millos_platform', r.name);
    END IF;
  END LOOP;
END $$;

-- 2. One HMAC key per weighbridge edge gateway. Generated in the database, shown once at registration.
CREATE TABLE device_secret (
  tenant_id uuid NOT NULL REFERENCES tenant(id), device_code text NOT NULL, hmac_key bytea NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(), revoked_at timestamptz,
  PRIMARY KEY (tenant_id, device_code)
);

-- Registers (or re-keys) a weighbridge for the current mill and returns the new key in hex. Only this call ever sees it.
CREATE OR REPLACE FUNCTION device_register(p_plant uuid, p_code text) RETURNS text
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp AS $$
DECLARE t uuid := current_tenant(); k bytea := gen_random_bytes(32);
BEGIN
  IF t IS NULL THEN RAISE EXCEPTION 'no tenant context'; END IF;
  IF p_code IS NULL OR p_code !~ '^[A-Za-z0-9-]{1,32}$' THEN RAISE EXCEPTION 'invalid device code' USING ERRCODE = 'check_violation'; END IF;
  IF NOT EXISTS (SELECT 1 FROM plant WHERE id = p_plant AND tenant_id = t) THEN RAISE EXCEPTION 'unknown plant' USING ERRCODE = 'foreign_key_violation'; END IF;
  INSERT INTO device(tenant_id, plant_id, kind, code) VALUES (t, p_plant, 'WEIGHBRIDGE', p_code)
    ON CONFLICT (tenant_id, code) DO NOTHING;
  INSERT INTO device_secret(tenant_id, device_code, hmac_key) VALUES (t, p_code, k)
    ON CONFLICT (tenant_id, device_code) DO UPDATE SET hmac_key = EXCLUDED.hmac_key, created_at = now(), revoked_at = NULL;
  RETURN encode(k, 'hex');
END $$;

CREATE OR REPLACE FUNCTION device_revoke(p_code text) RETURNS boolean
LANGUAGE sql SECURITY DEFINER SET search_path = public, pg_temp AS $$
  UPDATE device_secret SET revoked_at = now() WHERE tenant_id = current_tenant() AND device_code = p_code AND revoked_at IS NULL RETURNING true
$$;

-- True when the signature matches the canonical reading under this mill's active key for that device.
-- Canonical form is shared with in.millos.domain.gate.WeighbridgeReading and the edge gateway.
CREATE OR REPLACE FUNCTION weighment_signature_ok(p_device text, p_token text, p_kg bigint, p_epoch bigint, p_nonce text, p_sig text) RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public, pg_temp AS $$
  SELECT coalesce((
    SELECT encode(hmac(convert_to(concat_ws('|', 'millos-wb-v1', p_device, p_token, p_kg::text, p_epoch::text, p_nonce), 'UTF8'), s.hmac_key, 'sha256'), 'hex') = lower(p_sig)
    FROM device_secret s WHERE s.tenant_id = current_tenant() AND s.device_code = p_device AND s.revoked_at IS NULL), false)
$$;

-- 3. Weighments carry the signed reading. The database itself refuses an unsigned live weight from the application role.
ALTER TABLE weighment ADD COLUMN signature text, ADD COLUMN signed_epoch bigint, ADD COLUMN nonce text;
CREATE UNIQUE INDEX weighment_nonce_once ON weighment (tenant_id, device_id, nonce) WHERE nonce IS NOT NULL;

-- Mill setting 'weighbridge': {"requireSignedReadings": true, "maxReadingAgeSeconds": 900}. Missing means required.
CREATE OR REPLACE FUNCTION weighbridge_setting(p_key text, p_default text) RETURNS text LANGUAGE sql STABLE AS $$
  SELECT coalesce((SELECT value ->> p_key FROM tenant_setting WHERE tenant_id = current_tenant() AND key = 'weighbridge'), p_default)
$$;

CREATE OR REPLACE FUNCTION weighment_verify() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE tok text;
BEGIN
  IF NEW.manual THEN RETURN NEW; END IF;
  IF NEW.signature IS NULL THEN
    -- Migrations and seeds run as the schema owner; every application write runs as millos_app and must be signed.
    IF current_user IN ('millos_app', 'millos_platform') AND weighbridge_setting('requireSignedReadings', 'true')::boolean THEN
      RAISE EXCEPTION 'live weight without a weighbridge signature' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.signed_epoch IS NULL OR NEW.nonce IS NULL THEN
    RAISE EXCEPTION 'signed weight needs its time and nonce' USING ERRCODE = 'check_violation';
  END IF;
  IF abs(extract(epoch FROM now())::bigint - NEW.signed_epoch) > weighbridge_setting('maxReadingAgeSeconds', '900')::bigint THEN
    RAISE EXCEPTION 'weighbridge reading is too old' USING ERRCODE = 'check_violation';
  END IF;
  tok := NEW.token_id::text;
  IF NOT weighment_signature_ok(NEW.device_id, tok, NEW.kg, NEW.signed_epoch, NEW.nonce, NEW.signature) THEN
    RAISE EXCEPTION 'weighbridge signature does not match' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER weighment_verify BEFORE INSERT ON weighment FOR EACH ROW EXECUTE FUNCTION weighment_verify();

-- 4. Gate token: manual weights wait for a second person; approved cancellation is a terminal stage with a reason.
ALTER TABLE gate_token DROP CONSTRAINT gate_token_stage_check;
ALTER TABLE gate_token ADD CONSTRAINT gate_token_stage_check
  CHECK (stage IN ('GATE_ENTRY','QUALITY','GROSS_WEIGHT','UNLOADING','TARE_WEIGHT','BILLING','GATE_PASS','EXITED','REJECTED','CANCELLED'));
ALTER TABLE gate_token ADD COLUMN manual_pending boolean NOT NULL DEFAULT false, ADD COLUMN manual_entered_by text,
  ADD COLUMN manual_approved_by text, ADD COLUMN cancel_reason text;
ALTER TABLE gate_token ADD CONSTRAINT gate_token_cancel_reason CHECK (stage <> 'CANCELLED' OR length(trim(coalesce(cancel_reason,''))) > 0);
ALTER TABLE gate_token ADD CONSTRAINT gate_token_maker_checker CHECK (manual_approved_by IS NULL OR manual_approved_by IS DISTINCT FROM manual_entered_by);
-- A bill can never exist for a token whose manual weight is still unapproved.
CREATE OR REPLACE FUNCTION purchase_bill_requires_approval() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF EXISTS (SELECT 1 FROM gate_token WHERE id = NEW.token_id AND manual_pending) THEN
    RAISE EXCEPTION 'manual weight on this token is not approved' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER purchase_bill_requires_approval BEFORE INSERT ON purchase_bill FOR EACH ROW EXECUTE FUNCTION purchase_bill_requires_approval();

-- 5. The bill keeps the quality values it was computed from (taken from the lab result on the token, not retyped).
ALTER TABLE purchase_bill ADD COLUMN moisture_pct numeric(5,2), ADD COLUMN fm_pct numeric(5,2), ADD COLUMN plant_id uuid;

SELECT apply_tenant_rls();

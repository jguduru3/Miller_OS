-- Users and roles become the mill's own: invited by email, linked at first sign-in, roles read from here on every
-- request (so switching someone off works at once), and the mill can never lose its last owner.

ALTER TABLE app_user ADD COLUMN invited_by text, ADD COLUMN last_seen_at timestamptz;
ALTER TABLE app_user ADD CONSTRAINT app_user_email_lower CHECK (email IS NULL OR email = lower(email)) NOT VALID;
-- An invited user waits as 'invite:<email>' until they first sign in with that email.
CREATE UNIQUE INDEX app_user_email_once ON app_user (tenant_id, email) WHERE email IS NOT NULL;
ALTER TABLE user_role ADD CONSTRAINT user_role_known CHECK (role IN ('OWNER','MILL_MANAGER','GATE_WATCHMAN','WEIGHBRIDGE_OPERATOR','QC_MANAGER','PURCHASE_MANAGER',
  'PRODUCTION_MANAGER','STORE_MANAGER','SALES','ACCOUNTANT','CA','MAINTENANCE')) NOT VALID;

-- A mill that has users always has an active owner. Checked at commit, so roles can be swapped within one change.
CREATE OR REPLACE FUNCTION mill_keeps_an_owner() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE t uuid := coalesce(NEW.tenant_id, OLD.tenant_id);
BEGIN
  IF EXISTS (SELECT 1 FROM app_user WHERE tenant_id = t)
     AND NOT EXISTS (SELECT 1 FROM user_role r JOIN app_user u ON u.id = r.user_id
                     WHERE r.tenant_id = t AND r.role = 'OWNER' AND u.active) THEN
    RAISE EXCEPTION 'the mill must keep at least one active owner' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER user_role_keeps_owner AFTER DELETE OR UPDATE ON user_role DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION mill_keeps_an_owner();
CREATE CONSTRAINT TRIGGER app_user_keeps_owner AFTER UPDATE OF active ON app_user DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION mill_keeps_an_owner();

-- Party master: PAN for sellers, and a quick lookup by name within a type.
ALTER TABLE party ADD COLUMN pan text CHECK (pan IS NULL OR pan ~ '^[A-Z]{5}\d{4}[A-Z]$'), ADD COLUMN active boolean NOT NULL DEFAULT true;
CREATE INDEX party_kind_name ON party (tenant_id, kind, lower(name));

SELECT apply_tenant_rls();

-- Users and roles: the last active owner cannot be removed or switched off; an owner swap inside one change is fine;
-- unknown roles and duplicate emails are refused; isolation.
SET ROLE postgres;
INSERT INTO tenant(id, code, name, status) VALUES ('11111111-1111-1111-1111-111111111111','MAAHA','Mill A','ACTIVE'),
                                                   ('22222222-2222-2222-2222-222222222222','MBBBB','Mill B','ACTIVE');
SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);

INSERT INTO app_user(id, tenant_id, idp_subject, email, display_name) VALUES
  ('a0000000-0000-0000-0000-000000000001', current_tenant(), 'sub-owner', 'owner@mill-a.in', 'Shalender'),
  ('a0000000-0000-0000-0000-000000000002', current_tenant(), 'invite:acct@mill-a.in', 'acct@mill-a.in', 'Lakshmi');
INSERT INTO user_role(tenant_id, user_id, role) VALUES (current_tenant(), 'a0000000-0000-0000-0000-000000000001', 'OWNER'),
                                                      (current_tenant(), 'a0000000-0000-0000-0000-000000000002', 'ACCOUNTANT');

DO $$ BEGIN
  INSERT INTO user_role(tenant_id, user_id, role) VALUES (current_tenant(), 'a0000000-0000-0000-0000-000000000002', 'PLATFORM_ADMIN');
  RAISE EXCEPTION 'ASSERTION FAILED: platform role handed out by a mill';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  INSERT INTO app_user(tenant_id, idp_subject, email, display_name) VALUES (current_tenant(), 'sub-x', 'acct@mill-a.in', 'Someone');
  RAISE EXCEPTION 'ASSERTION FAILED: same email twice';
EXCEPTION WHEN unique_violation THEN NULL; END $$;

-- The only owner cannot lose the role, nor be switched off (checked at commit).
DO $$ BEGIN
  DELETE FROM user_role WHERE role = 'OWNER';
  SET CONSTRAINTS ALL IMMEDIATE;
  RAISE EXCEPTION 'ASSERTION FAILED: last owner removed';
EXCEPTION WHEN check_violation THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;
DO $$ BEGIN
  UPDATE app_user SET active = false WHERE id = 'a0000000-0000-0000-0000-000000000001';
  SET CONSTRAINTS ALL IMMEDIATE;
  RAISE EXCEPTION 'ASSERTION FAILED: last owner switched off';
EXCEPTION WHEN check_violation THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;

-- Handing ownership over in one change is allowed.
BEGIN;
INSERT INTO user_role(tenant_id, user_id, role) VALUES (current_tenant(), 'a0000000-0000-0000-0000-000000000002', 'OWNER');
DELETE FROM user_role WHERE user_id = 'a0000000-0000-0000-0000-000000000001' AND role = 'OWNER';
COMMIT;
SELECT pg_temp.check((SELECT count(*) FROM user_role WHERE role = 'OWNER') = 1, 'ownership handed over');

SELECT set_config('app.tenant_id','22222222-2222-2222-2222-222222222222', false);
SELECT pg_temp.check((SELECT count(*) FROM app_user) + (SELECT count(*) FROM user_role) = 0, 'mill B sees nothing');
RESET ROLE;

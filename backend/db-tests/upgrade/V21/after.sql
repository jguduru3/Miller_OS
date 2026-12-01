SELECT pg_temp.check((SELECT value ->> 'requireSignedReadings' FROM tenant_setting WHERE tenant_id = '11111111-1111-1111-1111-111111111111' AND key = 'weighbridge') = 'false',
  'the mill without keys keeps unsigned weighing');
SELECT pg_temp.check(NOT EXISTS (SELECT 1 FROM tenant_setting WHERE tenant_id = '22222222-2222-2222-2222-222222222222' AND key = 'weighbridge'), 'the mill with a key keeps the secure default');
SELECT pg_temp.check((SELECT value ->> 'requireSignedReadings' FROM tenant_setting WHERE tenant_id = '33333333-3333-3333-3333-333333333333') = 'true', 'the mill that chose keeps its choice');
-- The unsigned mill can still weigh as it does today.
SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);
INSERT INTO weighment(tenant_id, token_id, kind, kg, stable, manual, device_id) VALUES (current_tenant(),'7f3c2a10-0000-4000-8000-000000000001','GROSS',31000,true,false,'WB-1');
RESET ROLE;
-- A mill created after the upgrade starts with signing required.
INSERT INTO tenant(id, code, name, status) VALUES ('44444444-4444-4444-4444-444444444444','NEWM','New Mill','ACTIVE');
SELECT pg_temp.check(NOT EXISTS (SELECT 1 FROM tenant_setting WHERE tenant_id = '44444444-4444-4444-4444-444444444444'), 'a new mill gets the secure default');

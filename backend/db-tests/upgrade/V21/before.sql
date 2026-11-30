-- Three live mills before V21: one weighs unsigned (no keys), one has registered a weighbridge key, one chose explicitly.
INSERT INTO tenant(id, code, name, status) VALUES
  ('11111111-1111-1111-1111-111111111111','LIVEA','Unsigned Mill','ACTIVE'),
  ('22222222-2222-2222-2222-222222222222','LIVEB','Keyed Mill','ACTIVE'),
  ('33333333-3333-3333-3333-333333333333','LIVEC','Chosen Mill','ACTIVE');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1');
INSERT INTO device_secret(tenant_id, device_code, hmac_key) VALUES ('22222222-2222-2222-2222-222222222222','WB-1', convert_to('k','UTF8'));
INSERT INTO tenant_setting(tenant_id, key, value, updated_by) VALUES ('33333333-3333-3333-3333-333333333333','weighbridge','{"requireSignedReadings": true}','owner');
INSERT INTO gate_token(id, tenant_id, plant_id, token_no, vehicle_no, party_name, purchase_type, stage)
  VALUES ('7f3c2a10-0000-4000-8000-000000000001','11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001',1,'TS 05 UB 1','Ramulu','DIRECT','GROSS_WEIGHT');

-- Data as a mill would have it just before V17: a 'Parboiled' agreement, a rejected note without a reason, and a CMR
-- truck in the yard with no agreement (CMR trucks never had one before).
INSERT INTO tenant(id, code, name, status) VALUES ('11111111-1111-1111-1111-111111111111','OLD','Old Mill','ACTIVE');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1');
INSERT INTO cmr_agreement(id, tenant_id, state_code, season, agency, rice_type, paddy_allotted_mt, outturn_pct, deadline)
  VALUES ('c0000000-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','36','Kharif','TSCSC','Parboiled',100,68, current_date + 30);
INSERT INTO cmr_ack(tenant_id, agreement_id, ack_no, depot, lorry_no, bags, rice_mt, result, delivered_on)
  VALUES ('11111111-1111-1111-1111-111111111111','c0000000-0000-0000-0000-000000000001','ACK-1','D1','TS 05 UB 1',100,5,'REJECTED',current_date);
INSERT INTO gate_token(id, tenant_id, plant_id, token_no, vehicle_no, party_name, purchase_type, stage)
  VALUES ('7f3c2a10-0000-4000-8000-000000000001','11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001',1,'TS 05 UB 9','Civil Supplies','CMR','GROSS_WEIGHT');

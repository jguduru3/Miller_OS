-- After V17: old data normalised, the CMR truck in the yard can finish, old agreements still editable, new CMR trucks need an agreement.
SELECT pg_temp.check((SELECT rice_type FROM cmr_agreement) = 'BOILED', 'Parboiled normalised to BOILED');
SELECT pg_temp.check((SELECT result_reason FROM cmr_ack) IS NOT NULL, 'old rejection given a placeholder reason');
UPDATE gate_token SET stage = 'UNLOADING' WHERE token_no = 1;
SELECT pg_temp.check((SELECT stage FROM gate_token WHERE token_no = 1) = 'UNLOADING', 'legacy CMR truck in the yard can move on');
UPDATE cmr_agreement SET status = 'CLOSED';
DO $$ BEGIN
  INSERT INTO gate_token(tenant_id, plant_id, token_no, vehicle_no, party_name, purchase_type, stage)
    VALUES ('11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001',2,'TS 05 UB 8','Civil Supplies','CMR','GATE_ENTRY');
  RAISE EXCEPTION 'ASSERTION FAILED: new CMR truck without an agreement';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- LOCAL DEVELOPMENT ONLY. Two customers for the DEMO mill (Telangana, 36): one in-state on credit, one out-of-state.
UPDATE party SET state_code = '36' WHERE tenant_id = 'd0000000-0000-4000-8000-000000000001' AND kind = 'CUSTOMER' AND state_code IS NULL;
INSERT INTO party(tenant_id, kind, name, gstin, state_code, credit_limit_inr, phone, address) VALUES
  ('d0000000-0000-4000-8000-000000000001', 'CUSTOMER', 'Sri Venkateswara Traders', '36AABCS1234K1Z5', '36', 2500000, '9848022338', 'Hyderabad'),
  ('d0000000-0000-4000-8000-000000000001', 'CUSTOMER', 'Gulf Star Imports', '27AABCG1234M1Z2', '27', 1000000, '9820012345', 'Mumbai');

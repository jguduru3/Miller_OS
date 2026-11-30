-- Credit and debit notes: approver is not the requester; issued notes never change; a credit note settles invoices like a
-- receipt but never beyond what the invoice is worth; a debit note adds to it; balances agree; a filed month takes no notes.
SET ROLE postgres;
INSERT INTO tenant(id, code, name, status, state_code) VALUES ('11111111-1111-1111-1111-111111111111','MAAHA','Mill A','ACTIVE','36'),
                                                               ('22222222-2222-2222-2222-222222222222','MBBBB','Mill B','ACTIVE','36');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1');
INSERT INTO party(id, tenant_id, kind, name, state_code) VALUES ('bbbbbbbb-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','CUSTOMER','Shop','36');
INSERT INTO sales_order(id, tenant_id, plant_id, order_no, customer_id, place_of_supply, status, taxable, cgst, sgst, igst, total, created_by)
  VALUES ('cccccccc-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','aaaaaaaa-0000-0000-0000-000000000001','SO-1','bbbbbbbb-0000-0000-0000-000000000001','36','CONFIRMED',100000,2500,2500,0,105000,'s');
INSERT INTO sales_order_line(id, tenant_id, order_id, line_no, item, qty_mt, rate_per_qtl, gst_pct, dispatched_mt) VALUES (1,'11111111-1111-1111-1111-111111111111','cccccccc-0000-0000-0000-000000000001',1,'BRAN',50,200,5,0);
SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);
INSERT INTO dispatch(id, tenant_id, plant_id, order_id, invoice_no, invoice_date, vehicle_no, distance_km, eway_bill_no, compliance_mode, taxable, cgst, sgst, igst, total, created_by)
  VALUES ('dddddddd-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','cccccccc-0000-0000-0000-000000000001','U1/26-27/00001', current_date,'TS 05 UB 1234',120,'391012345678','MANUAL',100000,2500,2500,0,105000,'s');
INSERT INTO dispatch_line(id, tenant_id, dispatch_id, order_line_id, location, item, qty_mt) VALUES (1, current_tenant(),'dddddddd-0000-0000-0000-000000000001',1,'Godown 1','BRAN',50);
INSERT INTO receipt(id, tenant_id, plant_id, receipt_no, party_id, amount, mode, reference, received_on, created_by)
  VALUES ('eeeeeeee-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','RC-1','bbbbbbbb-0000-0000-0000-000000000001',100000,'RTGS','UTR12345678901',current_date,'acct');
INSERT INTO receipt_allocation(tenant_id, receipt_id, dispatch_id, amount) VALUES (current_tenant(),'eeeeeeee-0000-0000-0000-000000000001','dddddddd-0000-0000-0000-000000000001',100000);

-- A credit note of ₹10,500: asked by sales, issued by the owner (not by sales).
INSERT INTO sales_note(id, tenant_id, plant_id, dispatch_id, kind, reason_code, reason, taxable, cgst, sgst, igst, total, requested_by)
  VALUES ('f1000000-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','dddddddd-0000-0000-0000-000000000001','CREDIT','RATE_REDUCTION','Price agreed lower after weighment dispute',10000,250,250,0,10500,'sales');
DO $$ BEGIN
  UPDATE sales_note SET status = 'ISSUED', note_no = 'U1/26-27/C00001', note_date = current_date, decided_by = 'sales', decided_at = now();
  RAISE EXCEPTION 'ASSERTION FAILED: requester issued own note';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  INSERT INTO credit_note_allocation(tenant_id, note_id, dispatch_id, amount) VALUES (current_tenant(),'f1000000-0000-0000-0000-000000000001','dddddddd-0000-0000-0000-000000000001',5000);
  RAISE EXCEPTION 'ASSERTION FAILED: a requested note settled an invoice';
EXCEPTION WHEN check_violation THEN NULL; END $$;
UPDATE sales_note SET status = 'ISSUED', note_no = 'U1/26-27/C00001', note_date = current_date, decided_by = 'owner', decided_at = now();
-- ₹1,00,000 already received: only ₹5,000 of the note can settle this invoice; more is refused.
DO $$ BEGIN
  INSERT INTO credit_note_allocation(tenant_id, note_id, dispatch_id, amount) VALUES (current_tenant(),'f1000000-0000-0000-0000-000000000001','dddddddd-0000-0000-0000-000000000001',5001);
  RAISE EXCEPTION 'ASSERTION FAILED: invoice settled beyond its worth';
EXCEPTION WHEN check_violation THEN NULL; END $$;
INSERT INTO credit_note_allocation(tenant_id, note_id, dispatch_id, amount) VALUES (current_tenant(),'f1000000-0000-0000-0000-000000000001','dddddddd-0000-0000-0000-000000000001',5000);
SELECT pg_temp.check((SELECT total - settled FROM invoice_balance WHERE dispatch_id = 'dddddddd-0000-0000-0000-000000000001') = 0, 'invoice fully settled');
SELECT pg_temp.check((SELECT outstanding FROM customer_invoiced WHERE customer_id = 'bbbbbbbb-0000-0000-0000-000000000001') = -5500,
  'customer: 1,05,000 - 1,00,000 received - 10,500 credited = ₹5,500 in credit');
DO $$ BEGIN
  UPDATE sales_note SET reason = 'changed afterwards for no reason';
  RAISE EXCEPTION 'ASSERTION FAILED: issued note changed';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  DELETE FROM sales_note;
  RAISE EXCEPTION 'ASSERTION FAILED: note deleted';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- A debit note of ₹2,100 raises what the invoice is worth; the customer's credit absorbs it.
INSERT INTO sales_note(id, tenant_id, plant_id, dispatch_id, kind, reason_code, reason, taxable, cgst, sgst, igst, total, requested_by, status, note_no, note_date, decided_by, decided_at)
  VALUES ('f1000000-0000-0000-0000-000000000002', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','dddddddd-0000-0000-0000-000000000001','DEBIT','RATE_INCREASE','Freight agreed to be charged extra',2000,50,50,0,2100,'sales','ISSUED','U1/26-27/D00001',current_date,'owner',now());
SELECT pg_temp.check((SELECT total FROM invoice_balance WHERE dispatch_id = 'dddddddd-0000-0000-0000-000000000001') = 107100, 'invoice worth 1,05,000 + 2,100');
SELECT pg_temp.check((SELECT outstanding FROM customer_invoiced WHERE customer_id = 'bbbbbbbb-0000-0000-0000-000000000001') = -3400, 'credit now ₹3,400');
DO $$ BEGIN
  INSERT INTO sales_note(tenant_id, plant_id, dispatch_id, kind, reason_code, reason, taxable, cgst, sgst, igst, total, requested_by)
    VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','dddddddd-0000-0000-0000-000000000001','DEBIT','RETURN','Debit note cannot be a return',100,0,0,0,100,'sales');
  RAISE EXCEPTION 'ASSERTION FAILED: debit note for a return';
EXCEPTION WHEN check_violation THEN NULL; END $$;

-- A filed GSTR-1 month takes no note.
INSERT INTO gst_return_filing(tenant_id, period, return_type, arn, filed_on, filed_by, invoices, taxable, tax) VALUES (current_tenant(), to_char(current_date, 'YYYY-MM'),'GSTR1','AA3611260123456', current_date,'acct',1,100000,5000);
INSERT INTO sales_note(id, tenant_id, plant_id, dispatch_id, kind, reason_code, reason, taxable, cgst, sgst, igst, total, requested_by)
  VALUES ('f1000000-0000-0000-0000-000000000003', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','dddddddd-0000-0000-0000-000000000001','CREDIT','QUALITY_ALLOWANCE','Moisture above contract on arrival',1000,25,25,0,1050,'sales');
DO $$ BEGIN
  UPDATE sales_note SET status = 'ISSUED', note_no = 'U1/26-27/C00002', note_date = current_date, decided_by = 'owner', decided_at = now() WHERE id = 'f1000000-0000-0000-0000-000000000003';
  RAISE EXCEPTION 'ASSERTION FAILED: note issued into a filed month';
EXCEPTION WHEN check_violation THEN NULL; END $$;

SELECT set_config('app.tenant_id','22222222-2222-2222-2222-222222222222', false);
SELECT pg_temp.check((SELECT count(*) FROM sales_note) + (SELECT count(*) FROM credit_note_allocation) = 0, 'mill B sees nothing');
RESET ROLE;

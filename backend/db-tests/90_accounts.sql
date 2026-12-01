-- Accounts: Income Tax cash limits, invoices and bills never settled beyond their total, receipts never spent twice,
-- maker-checker on payments and receipt cancellations, money records never edited, balances, isolation.
SET ROLE postgres;
INSERT INTO tenant(id, code, name, status, state_code) VALUES ('11111111-1111-1111-1111-111111111111','MAAHA','Mill A','ACTIVE','03'),
                                                               ('22222222-2222-2222-2222-222222222222','MBBBB','Mill B','ACTIVE','03');
INSERT INTO plant(id, tenant_id, code, name) VALUES ('aaaaaaaa-0000-0000-0000-000000000001','11111111-1111-1111-1111-111111111111','U1','Unit 1');
SET ROLE millos_app;
SELECT set_config('app.tenant_id','11111111-1111-1111-1111-111111111111', false);

INSERT INTO party(id, tenant_id, kind, name, state_code, credit_limit_inr) VALUES ('c0000000-0000-0000-0000-00000000000c', current_tenant(), 'CUSTOMER', 'Sharma Wholesale', '03', 500000);
INSERT INTO sales_order(id, tenant_id, plant_id, order_no, customer_id, place_of_supply, status, taxable, cgst, sgst, igst, total, created_by)
  VALUES ('50000000-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','SO-U1-00001','c0000000-0000-0000-0000-00000000000c','03','CONFIRMED',40000,1000,1000,0,42000,'sales');
INSERT INTO dispatch(id, tenant_id, plant_id, order_id, invoice_no, invoice_date, vehicle_no, compliance_mode, taxable, cgst, sgst, igst, total, created_by)
  VALUES ('d1000000-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','50000000-0000-0000-0000-000000000001','U1/26-27/00001',current_date,'PB 10 AB 4521','MANUAL',40000,1000,1000,0,42000,'store');

-- Cash of ₹2 lakh or more is refused (Sec 269ST); a bank receipt needs its reference.
DO $$ BEGIN
  INSERT INTO receipt(tenant_id, plant_id, receipt_no, party_id, amount, mode, received_on, created_by)
    VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','RC-U1-00001','c0000000-0000-0000-0000-00000000000c',200000,'CASH',current_date,'acct');
  RAISE EXCEPTION 'ASSERTION FAILED: cash of 2 lakh accepted';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  INSERT INTO receipt(tenant_id, plant_id, receipt_no, party_id, amount, mode, received_on, created_by)
    VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','RC-U1-00001','c0000000-0000-0000-0000-00000000000c',30000,'NEFT',current_date,'acct');
  RAISE EXCEPTION 'ASSERTION FAILED: bank receipt without reference';
EXCEPTION WHEN check_violation THEN NULL; END $$;

INSERT INTO receipt(id, tenant_id, plant_id, receipt_no, party_id, amount, mode, reference, received_on, created_by) VALUES
  ('e1000000-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','RC-U1-00001','c0000000-0000-0000-0000-00000000000c',30000,'NEFT','SBIN226123456789',current_date,'acct'),
  ('e1000000-0000-0000-0000-000000000002', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','RC-U1-00002','c0000000-0000-0000-0000-00000000000c',20000,'CASH',NULL,current_date,'acct');
INSERT INTO receipt_allocation(tenant_id, receipt_id, dispatch_id, amount) VALUES (current_tenant(),'e1000000-0000-0000-0000-000000000001','d1000000-0000-0000-0000-000000000001',30000);
-- 12,000 is left on the invoice: 12,000.01 is refused, and a receipt cannot be spent beyond itself.
DO $$ BEGIN
  INSERT INTO receipt_allocation(tenant_id, receipt_id, dispatch_id, amount) VALUES (current_tenant(),'e1000000-0000-0000-0000-000000000002','d1000000-0000-0000-0000-000000000001',12000.01);
  RAISE EXCEPTION 'ASSERTION FAILED: invoice settled beyond total';
EXCEPTION WHEN check_violation THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;
DO $$ BEGIN
  INSERT INTO receipt_allocation(tenant_id, receipt_id, dispatch_id, amount) VALUES (current_tenant(),'e1000000-0000-0000-0000-000000000001','d1000000-0000-0000-0000-000000000001',1);
  RAISE EXCEPTION 'ASSERTION FAILED: receipt spent twice';
EXCEPTION WHEN check_violation THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;
INSERT INTO receipt_allocation(tenant_id, receipt_id, dispatch_id, amount) VALUES (current_tenant(),'e1000000-0000-0000-0000-000000000002','d1000000-0000-0000-0000-000000000001',12000);
SELECT pg_temp.check((SELECT outstanding FROM customer_invoiced) = -8000, 'customer paid 50,000 on 42,000: 8,000 on account');
SELECT pg_temp.check((SELECT total - settled FROM invoice_balance) = 0, 'invoice fully settled');

-- Receipts are never edited; a cancellation is by someone else, with a reason, and frees the invoice.
DO $$ BEGIN
  UPDATE receipt SET amount = 1;
  RAISE EXCEPTION 'ASSERTION FAILED: receipt edited';
EXCEPTION WHEN raise_exception THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;
DO $$ BEGIN
  INSERT INTO receipt_cancellation(receipt_id, tenant_id, cancelled_by, reason) VALUES ('e1000000-0000-0000-0000-000000000002', current_tenant(), 'acct', 'cash was counted twice by the cashier');
  RAISE EXCEPTION 'ASSERTION FAILED: own receipt cancelled';
EXCEPTION WHEN check_violation THEN NULL; END $$;
INSERT INTO receipt_cancellation(receipt_id, tenant_id, cancelled_by, reason) VALUES ('e1000000-0000-0000-0000-000000000002', current_tenant(), 'owner', 'cash was counted twice by the cashier');
SELECT pg_temp.check((SELECT outstanding FROM customer_invoiced) = 12000 AND (SELECT total - settled FROM invoice_balance) = 12000, 'cancelled receipt no longer counts');

-- Payments: cash above ₹10,000 only to a farmer (Sec 40A(3)); never beyond the bill; decided once by someone else.
INSERT INTO gate_token(id, tenant_id, plant_id, token_no, vehicle_no, party_name, purchase_type, stage)
  VALUES ('7f3c2a10-0000-4000-8000-000000009001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001',9001,'PB 10 AB 4521','Gurpreet Singh','DIRECT','BILLING');
INSERT INTO purchase_bill(id, tenant_id, token_id, bill_no, payable_qtl, rate_per_qtl, paddy_value, net_payable, plant_id)
  VALUES ('b1000000-0000-0000-0000-000000000001', current_tenant(),'7f3c2a10-0000-4000-8000-000000009001','PB-U1-9001',100,2300,230000,230000,'aaaaaaaa-0000-0000-0000-000000000001');
DO $$ BEGIN
  INSERT INTO payment(tenant_id, plant_id, payment_no, payee_name, payee_kind, amount, mode, status, requested_by)
    VALUES (current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','PY-U1-00001','Raju Transport','TRANSPORTER',10000.01,'CASH','PENDING','acct');
  RAISE EXCEPTION 'ASSERTION FAILED: cash above 10,000 to a transporter';
EXCEPTION WHEN check_violation THEN NULL; END $$;
INSERT INTO payment(id, tenant_id, plant_id, payment_no, payee_name, payee_kind, amount, mode, status, requested_by) VALUES
  ('f1000000-0000-0000-0000-000000000001', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','PY-U1-00001','Gurpreet Singh','FARMER',150000,'CASH','PENDING','acct');
INSERT INTO payment_allocation(tenant_id, payment_id, purchase_bill_id, amount) VALUES (current_tenant(),'f1000000-0000-0000-0000-000000000001','b1000000-0000-0000-0000-000000000001',150000);
INSERT INTO payment(id, tenant_id, plant_id, payment_no, payee_name, payee_kind, amount, mode, reference, status, requested_by) VALUES
  ('f1000000-0000-0000-0000-000000000002', current_tenant(),'aaaaaaaa-0000-0000-0000-000000000001','PY-U1-00002','Gurpreet Singh','FARMER',80000.01,'RTGS','SBIN226123456789','PENDING','acct');
DO $$ BEGIN
  INSERT INTO payment_allocation(tenant_id, payment_id, purchase_bill_id, amount) VALUES (current_tenant(),'f1000000-0000-0000-0000-000000000002','b1000000-0000-0000-0000-000000000001',80000.01);
  RAISE EXCEPTION 'ASSERTION FAILED: bill paid beyond what is owed';
EXCEPTION WHEN check_violation THEN IF SQLERRM LIKE 'ASSERTION%' THEN RAISE; END IF; END $$;
DO $$ BEGIN
  UPDATE payment SET status = 'PAID', decided_by = 'acct', paid_on = current_date WHERE payment_no = 'PY-U1-00001';
  RAISE EXCEPTION 'ASSERTION FAILED: own payment approved';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  UPDATE payment SET amount = 1 WHERE payment_no = 'PY-U1-00001';
  RAISE EXCEPTION 'ASSERTION FAILED: payment amount edited';
EXCEPTION WHEN check_violation THEN NULL; END $$;
DO $$ BEGIN
  UPDATE payment SET decided_by = 'owner' WHERE payment_no = 'PY-U1-00001';
  RAISE EXCEPTION 'ASSERTION FAILED: pending payment stamped without a decision';
EXCEPTION WHEN check_violation THEN NULL; END $$;
UPDATE payment SET status = 'PAID', decided_by = 'owner', decided_at = now(), paid_on = current_date WHERE payment_no = 'PY-U1-00001';
DO $$ BEGIN
  UPDATE payment SET status = 'REJECTED', decision_reason = 'second thoughts' WHERE payment_no = 'PY-U1-00001';
  RAISE EXCEPTION 'ASSERTION FAILED: decided payment changed';
EXCEPTION WHEN check_violation THEN NULL; END $$;
SELECT pg_temp.check((SELECT paid FROM bill_balance) = 150000 AND (SELECT net_payable - paid - pending FROM bill_balance) = 80000, 'bill: 1.5 L paid, 80,000 due');

SELECT set_config('app.tenant_id','22222222-2222-2222-2222-222222222222', false);
SELECT pg_temp.check((SELECT count(*) FROM receipt) + (SELECT count(*) FROM payment) + (SELECT count(*) FROM bill_balance) + (SELECT count(*) FROM invoice_balance) = 0, 'mill B sees nothing');

RESET ROLE;
SELECT pg_temp.check((SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
  JOIN information_schema.columns col ON col.table_schema = n.nspname AND col.table_name = c.relname AND col.column_name = 'tenant_id'
  WHERE n.nspname = 'public' AND c.relkind = 'r' AND NOT (c.relrowsecurity AND c.relforcerowsecurity)) = 0, 'every tenant table forces RLS');

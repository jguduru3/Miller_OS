SELECT pg_temp.check((SELECT total FROM invoice_balance) = 42000 AND (SELECT settled FROM invoice_balance) = 30000, 'invoice balance unchanged by the upgrade');
SELECT pg_temp.check((SELECT invoiced FROM customer_invoiced) = 42000 AND (SELECT outstanding FROM customer_invoiced) = 12000, 'customer balance unchanged');
SELECT pg_temp.check((SELECT format_type(atttypid, atttypmod) FROM pg_attribute WHERE attrelid = 'invoice_balance'::regclass AND attname = 'total') = 'numeric(14,2)',
  'invoice_balance.total keeps its type');
-- The over-settlement guard still holds after it was redefined.
DO $$ BEGIN
  INSERT INTO receipt_allocation(tenant_id, receipt_id, dispatch_id, amount) VALUES ('11111111-1111-1111-1111-111111111111','eeeeeeee-0000-0000-0000-000000000001','dddddddd-0000-0000-0000-000000000001',12001);
  RAISE EXCEPTION 'ASSERTION FAILED: settled beyond the invoice after upgrade';
EXCEPTION WHEN check_violation THEN NULL; END $$;

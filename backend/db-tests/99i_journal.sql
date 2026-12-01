-- Journal entries (V31): balanced at commit, at least two lines, never changed.
\set ON_ERROR_STOP 1
INSERT INTO tenant(id, code, name, status) VALUES ('f0000000-0000-4000-8000-000000000001', 'JRNLT', 'Journal test', 'ACTIVE') ON CONFLICT DO NOTHING;
INSERT INTO plant(id, tenant_id, code, name) VALUES ('f0000000-0000-4000-8000-0000000000a1', 'f0000000-0000-4000-8000-000000000001', 'U1', 'Unit 1') ON CONFLICT DO NOTHING;
-- An unbalanced entry is refused at commit.
DO $$ BEGIN
  BEGIN
    PERFORM set_config('app.tenant_id', 'f0000000-0000-4000-8000-000000000001', true);
    INSERT INTO journal_entry(id, tenant_id, plant_id, entry_no, entry_date, narration, created_by)
      VALUES ('f0000000-0000-4000-8000-0000000000e1', current_tenant(), 'f0000000-0000-4000-8000-0000000000a1', 'JV-T-1', current_date, 'Rent for November', 'x');
    INSERT INTO journal_line(tenant_id, entry_id, account_code, debit) VALUES (current_tenant(), 'f0000000-0000-4000-8000-0000000000e1', '6100', 25000);
    INSERT INTO journal_line(tenant_id, entry_id, account_code, credit) VALUES (current_tenant(), 'f0000000-0000-4000-8000-0000000000e1', '1110', 20000);
    SET CONSTRAINTS journal_entry_balanced IMMEDIATE;
    RAISE EXCEPTION 'FAIL: an unbalanced entry was accepted';
  EXCEPTION WHEN raise_exception THEN IF SQLERRM NOT LIKE '%does not balance%' THEN RAISE; END IF; END;
END $$;
-- A balanced entry is kept, and cannot be changed or deleted afterwards.
BEGIN;
SELECT set_config('app.tenant_id', 'f0000000-0000-4000-8000-000000000001', true);
INSERT INTO journal_entry(id, tenant_id, plant_id, entry_no, entry_date, narration, created_by)
  VALUES ('f0000000-0000-4000-8000-0000000000e2', current_tenant(), 'f0000000-0000-4000-8000-0000000000a1', 'JV-T-2', current_date, 'Rent for November', 'x');
INSERT INTO journal_line(tenant_id, entry_id, account_code, debit) VALUES (current_tenant(), 'f0000000-0000-4000-8000-0000000000e2', '6100', 25000);
INSERT INTO journal_line(tenant_id, entry_id, account_code, credit) VALUES (current_tenant(), 'f0000000-0000-4000-8000-0000000000e2', '1110', 25000);
COMMIT;
DO $$ BEGIN
  UPDATE journal_line SET debit = 1 WHERE entry_id = 'f0000000-0000-4000-8000-0000000000e2' AND debit > 0;
  RAISE EXCEPTION 'FAIL: a posted journal line was changed';
EXCEPTION WHEN raise_exception THEN IF SQLERRM LIKE 'FAIL%' THEN RAISE; END IF; END $$;
DO $$ BEGIN
  INSERT INTO journal_line(tenant_id, entry_id, account_code, debit, credit) VALUES ('f0000000-0000-4000-8000-000000000001', 'f0000000-0000-4000-8000-0000000000e2', '6100', 5, 5);
  RAISE EXCEPTION 'FAIL: a line both debit and credit was accepted';
EXCEPTION WHEN check_violation THEN NULL; END $$;
-- Tidy: the test mill's rows cannot be deleted (append-only), so this test keeps them under its own test tenant.
\echo 'PASS 99i_journal'

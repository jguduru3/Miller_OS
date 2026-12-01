-- Final accounts. The ledger is derived from what MillOS records (sales, notes, receipts, purchase bills, payments, wage
-- sheets); journal entries add what it does not (opening balances, expenses, fixed assets, depreciation, loans, capital).

-- The mill's own accounts, beside the standard ones the ledger posts to (codes 1000-5999 are kept for those).
CREATE TABLE ledger_account (
  tenant_id uuid NOT NULL REFERENCES tenant(id),
  code text NOT NULL CHECK (code ~ '^[6-9][0-9]{3}$'),
  name text NOT NULL CHECK (length(trim(name)) BETWEEN 2 AND 80),
  kind text NOT NULL CHECK (kind IN ('ASSET','LIABILITY','EQUITY','INCOME','EXPENSE')),
  grp text NOT NULL CHECK (length(trim(grp)) BETWEEN 2 AND 60),
  created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, code)
);

CREATE TABLE journal_entry (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL REFERENCES plant(id),
  entry_no text NOT NULL, entry_date date NOT NULL, narration text NOT NULL CHECK (length(trim(narration)) >= 5),
  reverses uuid REFERENCES journal_entry(id),
  created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tenant_id, entry_no)
);
CREATE TABLE journal_line (
  id bigserial PRIMARY KEY,
  tenant_id uuid NOT NULL REFERENCES tenant(id), entry_id uuid NOT NULL REFERENCES journal_entry(id),
  account_code text NOT NULL CHECK (account_code ~ '^[1-9][0-9]{3}$'),
  debit numeric(16,2) NOT NULL DEFAULT 0 CHECK (debit >= 0), credit numeric(16,2) NOT NULL DEFAULT 0 CHECK (credit >= 0),
  CHECK ((debit > 0) <> (credit > 0)),
  party text
);
CREATE INDEX journal_line_entry ON journal_line(entry_id);

-- Entries and lines never change; a mistake is put right by a reversing entry.
CREATE TRIGGER journal_entry_append_only BEFORE UPDATE OR DELETE ON journal_entry FOR EACH ROW EXECUTE FUNCTION forbid_mutation();
CREATE TRIGGER journal_line_append_only BEFORE UPDATE OR DELETE ON journal_line FOR EACH ROW EXECUTE FUNCTION forbid_mutation();

-- Every entry balances, checked when the transaction commits (after all its lines are in).
CREATE FUNCTION journal_balanced() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE d numeric; c numeric; n int;
BEGIN
  SELECT coalesce(sum(debit), 0), coalesce(sum(credit), 0), count(*) INTO d, c, n FROM journal_line WHERE entry_id = NEW.id;
  IF n < 2 THEN RAISE EXCEPTION 'Journal entry % needs at least two lines', NEW.entry_no; END IF;
  IF d <> c THEN RAISE EXCEPTION 'Journal entry % does not balance: debits % and credits %', NEW.entry_no, d, c; END IF;
  RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER journal_entry_balanced AFTER INSERT ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION journal_balanced();

SELECT apply_tenant_rls();

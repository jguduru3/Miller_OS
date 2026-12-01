-- Credit and debit notes against tax invoices. Asked for (REQUESTED), then issued or rejected by someone else; an issued
-- note has a number and date and is never changed. A credit note settles its invoice like a receipt (and the customer's
-- other open invoices, oldest first; what is left stays as the customer's credit); a debit note adds to its invoice.
CREATE TABLE sales_note (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL,
  dispatch_id uuid NOT NULL REFERENCES dispatch(id), kind text NOT NULL CHECK (kind IN ('CREDIT','DEBIT')),
  reason_code text NOT NULL CHECK (reason_code IN ('RETURN','RATE_REDUCTION','QUALITY_ALLOWANCE','RATE_INCREASE','OTHER')),
  reason text NOT NULL CHECK (length(trim(reason)) >= 10), return_location text,
  status text NOT NULL DEFAULT 'REQUESTED' CHECK (status IN ('REQUESTED','ISSUED','REJECTED')),
  note_no text CHECK (note_no IS NULL OR length(note_no) <= 16), note_date date, irn text CHECK (irn IS NULL OR irn ~ '^[0-9a-f]{64}$'),
  taxable numeric(14,2) NOT NULL CHECK (taxable > 0), cgst numeric(14,2) NOT NULL, sgst numeric(14,2) NOT NULL, igst numeric(14,2) NOT NULL, total numeric(14,2) NOT NULL,
  requested_by text NOT NULL, requested_at timestamptz NOT NULL DEFAULT now(), decided_by text, decided_at timestamptz, decision_reason text,
  UNIQUE (tenant_id, note_no),
  FOREIGN KEY (tenant_id, plant_id) REFERENCES plant (tenant_id, id),
  CONSTRAINT sales_note_kind_reason CHECK ((kind = 'CREDIT' AND reason_code <> 'RATE_INCREASE') OR (kind = 'DEBIT' AND reason_code IN ('RATE_INCREASE','OTHER'))),
  CONSTRAINT sales_note_return_location CHECK (reason_code <> 'RETURN' OR length(trim(coalesce(return_location, ''))) > 0),
  CONSTRAINT sales_note_issued_shape CHECK ((status = 'ISSUED') = (note_no IS NOT NULL AND note_date IS NOT NULL)),
  CONSTRAINT sales_note_decided CHECK ((status = 'REQUESTED') = (decided_by IS NULL)),
  CONSTRAINT sales_note_checker CHECK (decided_by IS NULL OR decided_by <> requested_by),
  CONSTRAINT sales_note_rejection_reason CHECK (status <> 'REJECTED' OR length(trim(coalesce(decision_reason, ''))) >= 5)
);

CREATE TABLE sales_note_line (
  id bigserial PRIMARY KEY, tenant_id uuid NOT NULL REFERENCES tenant(id), note_id uuid NOT NULL REFERENCES sales_note(id),
  dispatch_line_id bigint NOT NULL, item text NOT NULL, qty_mt numeric(14,3) NOT NULL CHECK (qty_mt > 0),
  rate_per_qtl numeric(10,2) NOT NULL CHECK (rate_per_qtl > 0), gst_pct numeric(5,2) NOT NULL, taxable numeric(14,2) NOT NULL,
  FOREIGN KEY (tenant_id, dispatch_line_id) REFERENCES dispatch_line (tenant_id, id)
);
CREATE TRIGGER sales_note_line_append_only BEFORE UPDATE OR DELETE ON sales_note_line FOR EACH ROW EXECUTE FUNCTION forbid_mutation();

-- A note is decided once; an issued or rejected note is never changed or deleted; a filed GSTR-1 month takes no notes.
CREATE OR REPLACE FUNCTION sales_note_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN RAISE EXCEPTION 'notes are never deleted' USING ERRCODE = 'check_violation'; END IF;
  IF TG_OP = 'UPDATE' THEN
    IF OLD.status <> 'REQUESTED' THEN RAISE EXCEPTION 'an issued or rejected note is never changed' USING ERRCODE = 'check_violation'; END IF;
    IF (NEW.dispatch_id, NEW.kind, NEW.reason_code, NEW.taxable, NEW.total, NEW.requested_by) IS DISTINCT FROM (OLD.dispatch_id, OLD.kind, OLD.reason_code, OLD.taxable, OLD.total, OLD.requested_by) THEN
      RAISE EXCEPTION 'a note''s amounts are fixed when asked for' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.status = 'ISSUED' AND EXISTS (SELECT 1 FROM gst_return_filing f WHERE f.tenant_id = NEW.tenant_id AND f.return_type = 'GSTR1' AND f.period = to_char(NEW.note_date, 'YYYY-MM')) THEN
    RAISE EXCEPTION 'GSTR-1 for % is filed; no note can be dated in that month', to_char(NEW.note_date, 'YYYY-MM') USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER sales_note_guard BEFORE INSERT OR UPDATE OR DELETE ON sales_note FOR EACH ROW EXECUTE FUNCTION sales_note_guard();

CREATE TABLE credit_note_allocation (
  id bigserial PRIMARY KEY, tenant_id uuid NOT NULL REFERENCES tenant(id), note_id uuid NOT NULL REFERENCES sales_note(id),
  dispatch_id uuid NOT NULL REFERENCES dispatch(id), amount numeric(14,2) NOT NULL CHECK (amount > 0)
);
CREATE TRIGGER credit_note_allocation_append_only BEFORE UPDATE OR DELETE ON credit_note_allocation FOR EACH ROW EXECUTE FUNCTION forbid_mutation();

-- What an invoice is worth now: its total plus issued debit notes.
CREATE OR REPLACE FUNCTION invoice_worth(p_dispatch uuid) RETURNS numeric LANGUAGE sql STABLE AS $$
  SELECT d.total + coalesce((SELECT sum(n.total) FROM sales_note n WHERE n.dispatch_id = d.id AND n.kind = 'DEBIT' AND n.status = 'ISSUED'), 0)
  FROM dispatch d WHERE d.id = p_dispatch
$$;
-- What has settled it: standing receipts and issued credit notes.
CREATE OR REPLACE FUNCTION invoice_settled(p_dispatch uuid) RETURNS numeric LANGUAGE sql STABLE AS $$
  SELECT coalesce((SELECT sum(a.amount) FROM receipt_allocation a WHERE a.dispatch_id = p_dispatch
                   AND NOT EXISTS (SELECT 1 FROM receipt_cancellation c WHERE c.receipt_id = a.receipt_id)), 0)
       + coalesce((SELECT sum(a.amount) FROM credit_note_allocation a WHERE a.dispatch_id = p_dispatch), 0)
$$;

-- Receipts and credit notes never settle an invoice beyond what it is worth; a receipt or note is never spent twice.
CREATE OR REPLACE FUNCTION receipt_allocation_within() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  PERFORM pg_advisory_xact_lock(hashtextextended('invoice_settle:' || NEW.dispatch_id::text, 0));
  IF invoice_settled(NEW.dispatch_id) + NEW.amount > invoice_worth(NEW.dispatch_id) THEN
    RAISE EXCEPTION 'invoice settled beyond its total' USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT coalesce(sum(amount), 0) FROM receipt_allocation WHERE receipt_id = NEW.receipt_id) + NEW.amount
     > (SELECT amount FROM receipt WHERE id = NEW.receipt_id) THEN
    RAISE EXCEPTION 'receipt allocated beyond its amount' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE OR REPLACE FUNCTION credit_note_allocation_within() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  PERFORM pg_advisory_xact_lock(hashtextextended('invoice_settle:' || NEW.dispatch_id::text, 0));
  IF NOT EXISTS (SELECT 1 FROM sales_note WHERE id = NEW.note_id AND kind = 'CREDIT' AND status = 'ISSUED') THEN
    RAISE EXCEPTION 'only an issued credit note settles invoices' USING ERRCODE = 'check_violation';
  END IF;
  IF invoice_settled(NEW.dispatch_id) + NEW.amount > invoice_worth(NEW.dispatch_id) THEN
    RAISE EXCEPTION 'invoice settled beyond its total' USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT coalesce(sum(amount), 0) FROM credit_note_allocation WHERE note_id = NEW.note_id) + NEW.amount > (SELECT total FROM sales_note WHERE id = NEW.note_id) THEN
    RAISE EXCEPTION 'credit note allocated beyond its amount' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER credit_note_allocation_within BEFORE INSERT ON credit_note_allocation FOR EACH ROW EXECUTE FUNCTION credit_note_allocation_within();

-- Customers owe invoices and debit notes, less standing receipts and issued credit notes. Same columns and types as before.
CREATE OR REPLACE VIEW customer_invoiced WITH (security_invoker = true) AS
  SELECT p.tenant_id, p.id AS customer_id, coalesce(i.invoiced, 0) + coalesce(n.debited, 0) AS invoiced, i.last_invoice,
         coalesce(r.received, 0) + coalesce(n.credited, 0) AS received,
         coalesce(i.invoiced, 0) + coalesce(n.debited, 0) - coalesce(r.received, 0) - coalesce(n.credited, 0) AS outstanding
  FROM party p
  LEFT JOIN (SELECT o.customer_id, sum(d.total) AS invoiced, max(d.invoice_date) AS last_invoice
             FROM dispatch d JOIN sales_order o ON o.id = d.order_id GROUP BY o.customer_id) i ON i.customer_id = p.id
  LEFT JOIN (SELECT rc.party_id, sum(rc.amount) AS received FROM receipt rc
             WHERE NOT EXISTS (SELECT 1 FROM receipt_cancellation c WHERE c.receipt_id = rc.id) GROUP BY rc.party_id) r ON r.party_id = p.id
  LEFT JOIN (SELECT o.customer_id, sum(n.total) FILTER (WHERE n.kind = 'CREDIT') AS credited, sum(n.total) FILTER (WHERE n.kind = 'DEBIT') AS debited
             FROM sales_note n JOIN dispatch d ON d.id = n.dispatch_id JOIN sales_order o ON o.id = d.order_id WHERE n.status = 'ISSUED' GROUP BY o.customer_id) n ON n.customer_id = p.id
  WHERE p.kind = 'CUSTOMER';

CREATE OR REPLACE VIEW invoice_balance WITH (security_invoker = true) AS
  SELECT d.tenant_id, d.plant_id, d.id AS dispatch_id, d.invoice_no, d.invoice_date, o.customer_id, invoice_worth(d.id)::numeric(14,2) AS total,
         invoice_settled(d.id) AS settled
  FROM dispatch d JOIN sales_order o ON o.id = d.order_id;

SELECT apply_tenant_rls();

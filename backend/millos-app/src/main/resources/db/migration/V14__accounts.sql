-- Accounts: customer receipts settled against invoices, payments to sellers settled against purchase bills, with the
-- Income Tax cash limits, maker-checker on payments and cancellations, and money records that are never edited.

CREATE TABLE receipt (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL,
  receipt_no text NOT NULL, party_id uuid NOT NULL REFERENCES party(id), amount numeric(14,2) NOT NULL CHECK (amount > 0),
  mode text NOT NULL CHECK (mode IN ('CASH','NEFT','RTGS','IMPS','UPI','CHEQUE')), reference text, received_on date NOT NULL,
  created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tenant_id, receipt_no), FOREIGN KEY (tenant_id, plant_id) REFERENCES plant (tenant_id, id),
  CONSTRAINT receipt_bank_reference CHECK (mode = 'CASH' OR reference IS NOT NULL),
  CONSTRAINT receipt_cash_269st CHECK (mode <> 'CASH' OR amount < 200000)
);
CREATE TRIGGER receipt_append_only BEFORE UPDATE OR DELETE ON receipt FOR EACH ROW EXECUTE FUNCTION forbid_mutation();

-- A wrong receipt is cancelled, not edited: by someone else, with a reason; its settlements stop counting.
CREATE TABLE receipt_cancellation (
  receipt_id uuid PRIMARY KEY REFERENCES receipt(id), tenant_id uuid NOT NULL REFERENCES tenant(id),
  cancelled_by text NOT NULL, reason text NOT NULL CHECK (length(trim(reason)) >= 10), cancelled_at timestamptz NOT NULL DEFAULT now()
);
CREATE TRIGGER receipt_cancellation_append_only BEFORE UPDATE OR DELETE ON receipt_cancellation FOR EACH ROW EXECUTE FUNCTION forbid_mutation();
CREATE OR REPLACE FUNCTION receipt_cancel_maker_checker() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF (SELECT created_by FROM receipt WHERE id = NEW.receipt_id) = NEW.cancelled_by THEN
    RAISE EXCEPTION 'the person who entered a receipt cannot cancel it' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER receipt_cancel_maker_checker BEFORE INSERT ON receipt_cancellation FOR EACH ROW EXECUTE FUNCTION receipt_cancel_maker_checker();

CREATE TABLE receipt_allocation (
  id bigserial, tenant_id uuid NOT NULL REFERENCES tenant(id), receipt_id uuid NOT NULL REFERENCES receipt(id),
  dispatch_id uuid NOT NULL REFERENCES dispatch(id), amount numeric(14,2) NOT NULL CHECK (amount > 0),
  PRIMARY KEY (tenant_id, id)
);
CREATE TRIGGER receipt_allocation_append_only BEFORE UPDATE OR DELETE ON receipt_allocation FOR EACH ROW EXECUTE FUNCTION forbid_mutation();
-- Never settle an invoice beyond its total, nor spend a receipt twice. Serialised per invoice.
CREATE OR REPLACE FUNCTION receipt_allocation_within() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  PERFORM pg_advisory_xact_lock(hashtextextended('invoice_settle:' || NEW.dispatch_id::text, 0));
  IF (SELECT coalesce(sum(a.amount), 0) FROM receipt_allocation a WHERE a.dispatch_id = NEW.dispatch_id
        AND NOT EXISTS (SELECT 1 FROM receipt_cancellation c WHERE c.receipt_id = a.receipt_id)) + NEW.amount
     > (SELECT total FROM dispatch WHERE id = NEW.dispatch_id) THEN
    RAISE EXCEPTION 'invoice settled beyond its total' USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT coalesce(sum(amount), 0) FROM receipt_allocation WHERE receipt_id = NEW.receipt_id) + NEW.amount
     > (SELECT amount FROM receipt WHERE id = NEW.receipt_id) THEN
    RAISE EXCEPTION 'receipt allocated beyond its amount' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER receipt_allocation_within BEFORE INSERT ON receipt_allocation FOR EACH ROW EXECUTE FUNCTION receipt_allocation_within();

CREATE TABLE payment (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL,
  payment_no text NOT NULL, payee_name text NOT NULL, payee_kind text NOT NULL CHECK (payee_kind IN ('FARMER','BROKER','TRADER','SUPPLIER','TRANSPORTER','AGENCY','OTHER')),
  amount numeric(14,2) NOT NULL CHECK (amount > 0), mode text NOT NULL CHECK (mode IN ('CASH','NEFT','RTGS','IMPS','UPI','CHEQUE')), reference text,
  status text NOT NULL CHECK (status IN ('PENDING','PAID','REJECTED')),
  requested_by text NOT NULL, requested_at timestamptz NOT NULL DEFAULT now(), decided_by text, decided_at timestamptz, decision_reason text, paid_on date,
  UNIQUE (tenant_id, payment_no), FOREIGN KEY (tenant_id, plant_id) REFERENCES plant (tenant_id, id),
  CONSTRAINT payment_bank_reference CHECK (mode = 'CASH' OR reference IS NOT NULL),
  CONSTRAINT payment_cash_40a3 CHECK (mode <> 'CASH' OR payee_kind = 'FARMER' OR amount <= 10000),
  CONSTRAINT payment_maker_checker CHECK (decided_by IS NULL OR decided_by <> requested_by),
  CONSTRAINT payment_reject_reason CHECK (status <> 'REJECTED' OR length(trim(coalesce(decision_reason,''))) > 0),
  CONSTRAINT payment_paid_on CHECK (status <> 'PAID' OR paid_on IS NOT NULL)
);
-- A payment moves once, PENDING to PAID or REJECTED; nothing else about it changes.
CREATE OR REPLACE FUNCTION payment_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' OR OLD.status <> 'PENDING' OR NEW.status = 'PENDING'
     OR (NEW.payee_name, NEW.payee_kind, NEW.amount, NEW.mode, NEW.reference, NEW.requested_by, NEW.payment_no)
        IS DISTINCT FROM (OLD.payee_name, OLD.payee_kind, OLD.amount, OLD.mode, OLD.reference, OLD.requested_by, OLD.payment_no) THEN
    RAISE EXCEPTION 'a payment is decided once and never edited' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER payment_guard BEFORE UPDATE OR DELETE ON payment FOR EACH ROW EXECUTE FUNCTION payment_guard();

CREATE TABLE payment_allocation (
  id bigserial, tenant_id uuid NOT NULL REFERENCES tenant(id), payment_id uuid NOT NULL REFERENCES payment(id),
  purchase_bill_id uuid NOT NULL REFERENCES purchase_bill(id), amount numeric(14,2) NOT NULL CHECK (amount > 0),
  PRIMARY KEY (tenant_id, id)
);
CREATE TRIGGER payment_allocation_append_only BEFORE UPDATE OR DELETE ON payment_allocation FOR EACH ROW EXECUTE FUNCTION forbid_mutation();
-- A bill is never paid (or put up for payment) beyond what is owed on it.
CREATE OR REPLACE FUNCTION payment_allocation_within() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  PERFORM pg_advisory_xact_lock(hashtextextended('bill_settle:' || NEW.purchase_bill_id::text, 0));
  IF (SELECT coalesce(sum(a.amount), 0) FROM payment_allocation a JOIN payment p ON p.id = a.payment_id
      WHERE a.purchase_bill_id = NEW.purchase_bill_id AND p.status <> 'REJECTED') + NEW.amount
     > (SELECT net_payable FROM purchase_bill WHERE id = NEW.purchase_bill_id) THEN
    RAISE EXCEPTION 'bill paid beyond what is owed' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER payment_allocation_within BEFORE INSERT ON payment_allocation FOR EACH ROW EXECUTE FUNCTION payment_allocation_within();

-- What each customer owes: invoices less receipts that stand (receipts on account count too).
CREATE OR REPLACE VIEW customer_invoiced WITH (security_invoker = true) AS
  SELECT p.tenant_id, p.id AS customer_id, coalesce(i.invoiced, 0) AS invoiced, i.last_invoice,
         coalesce(r.received, 0) AS received, coalesce(i.invoiced, 0) - coalesce(r.received, 0) AS outstanding
  FROM party p
  LEFT JOIN (SELECT o.customer_id, sum(d.total) AS invoiced, max(d.invoice_date) AS last_invoice
             FROM dispatch d JOIN sales_order o ON o.id = d.order_id GROUP BY o.customer_id) i ON i.customer_id = p.id
  LEFT JOIN (SELECT rc.party_id, sum(rc.amount) AS received FROM receipt rc
             WHERE NOT EXISTS (SELECT 1 FROM receipt_cancellation c WHERE c.receipt_id = rc.id) GROUP BY rc.party_id) r ON r.party_id = p.id
  WHERE p.kind = 'CUSTOMER';

-- Each invoice: settled and still due.
CREATE VIEW invoice_balance WITH (security_invoker = true) AS
  SELECT d.tenant_id, d.plant_id, d.id AS dispatch_id, d.invoice_no, d.invoice_date, o.customer_id, d.total,
         coalesce((SELECT sum(a.amount) FROM receipt_allocation a WHERE a.dispatch_id = d.id
                   AND NOT EXISTS (SELECT 1 FROM receipt_cancellation c WHERE c.receipt_id = a.receipt_id)), 0) AS settled
  FROM dispatch d JOIN sales_order o ON o.id = d.order_id;

-- Each purchase bill: paid, waiting for approval, still due.
CREATE VIEW bill_balance WITH (security_invoker = true) AS
  SELECT b.tenant_id, b.plant_id, b.id AS bill_id, b.bill_no, b.created_at::date AS bill_date, t.party_name AS payee, t.purchase_type, b.net_payable,
         coalesce((SELECT sum(a.amount) FROM payment_allocation a JOIN payment p ON p.id = a.payment_id WHERE a.purchase_bill_id = b.id AND p.status = 'PAID'), 0) AS paid,
         coalesce((SELECT sum(a.amount) FROM payment_allocation a JOIN payment p ON p.id = a.payment_id WHERE a.purchase_bill_id = b.id AND p.status = 'PENDING'), 0) AS pending
  FROM purchase_bill b JOIN gate_token t ON t.id = b.token_id WHERE b.status <> 'CANCELLED';

SELECT apply_tenant_rls();

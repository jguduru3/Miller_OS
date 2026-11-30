-- GST returns: a record of each return filed for a month (with the portal's ARN), and once GSTR-1 for a month is filed,
-- no invoice can be dated into that month, so the filed return and the books keep agreeing.
CREATE TABLE gst_return_filing (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id),
  period text NOT NULL CHECK (period ~ '^\d{4}-(0[1-9]|1[0-2])$'), return_type text NOT NULL CHECK (return_type IN ('GSTR1','GSTR3B')),
  arn text NOT NULL CHECK (arn ~ '^[A-Z0-9]{15}$'), filed_on date NOT NULL, filed_by text NOT NULL, recorded_at timestamptz NOT NULL DEFAULT now(),
  invoices int NOT NULL, taxable numeric(16,2) NOT NULL, tax numeric(16,2) NOT NULL,
  UNIQUE (tenant_id, period, return_type)
);
CREATE TRIGGER gst_return_filing_append_only BEFORE UPDATE OR DELETE ON gst_return_filing FOR EACH ROW EXECUTE FUNCTION forbid_mutation();

CREATE OR REPLACE FUNCTION dispatch_period_open() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF EXISTS (SELECT 1 FROM gst_return_filing f WHERE f.tenant_id = NEW.tenant_id AND f.return_type = 'GSTR1' AND f.period = to_char(NEW.invoice_date, 'YYYY-MM')) THEN
    RAISE EXCEPTION 'GSTR-1 for % is filed; no invoice can be dated in that month', to_char(NEW.invoice_date, 'YYYY-MM') USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER dispatch_period_open BEFORE INSERT ON dispatch FOR EACH ROW EXECUTE FUNCTION dispatch_period_open();

SELECT apply_tenant_rls();

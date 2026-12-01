-- Labour: workers and hamali gangs, daily attendance, piece work (bags) checked against what the gate and dispatch
-- recorded, advances, and wage sheets per period, approved by someone other than who prepared them. Once a period's
-- sheet is approved, its attendance and piece work are locked; approved wage lines change only to record payment.

CREATE TABLE gang (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL REFERENCES plant(id),
  name text NOT NULL CHECK (length(trim(name)) > 0), active boolean NOT NULL DEFAULT true, created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tenant_id, plant_id, name)
);

CREATE TABLE worker (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL REFERENCES plant(id),
  code text NOT NULL, name text NOT NULL CHECK (length(trim(name)) > 0), kind text NOT NULL CHECK (kind IN ('PERMANENT','CASUAL','HAMALI')),
  daily_rate numeric(10,2) CHECK (daily_rate >= 0), gang_id uuid REFERENCES gang(id), is_leader boolean NOT NULL DEFAULT false,
  uan text CHECK (uan IS NULL OR uan ~ '^\d{12}$'), esi_no text CHECK (esi_no IS NULL OR esi_no ~ '^(\d{10}|\d{17})$'),
  mobile text CHECK (mobile IS NULL OR mobile ~ '^[6-9]\d{9}$'), active boolean NOT NULL DEFAULT true,
  created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tenant_id, code),
  CONSTRAINT worker_daily_rate CHECK (kind = 'HAMALI' OR coalesce(daily_rate, 0) > 0)  -- an empty rate is not a rate
);
CREATE UNIQUE INDEX gang_one_leader ON worker (gang_id) WHERE is_leader;

CREATE TABLE attendance (
  tenant_id uuid NOT NULL REFERENCES tenant(id), worker_id uuid NOT NULL REFERENCES worker(id), work_date date NOT NULL,
  status text NOT NULL CHECK (status IN ('P','H','A')), marked_by text NOT NULL, marked_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (worker_id, work_date)
);

CREATE TABLE piece_work (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL REFERENCES plant(id),
  gang_id uuid NOT NULL REFERENCES gang(id), work_date date NOT NULL, activity text NOT NULL CHECK (activity IN ('UNLOAD','LOAD','STACK','OTHER')),
  bags int NOT NULL CHECK (bags > 0), rate_per_bag numeric(8,2) NOT NULL CHECK (rate_per_bag > 0 AND rate_per_bag <= 100), amount numeric(12,2) NOT NULL,
  recorded_bags int, override_reason text, recorded_by text NOT NULL, recorded_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT piece_work_amount CHECK (amount = round(bags * rate_per_bag, 2)),
  CONSTRAINT piece_work_claim CHECK (recorded_bags IS NULL OR bags <= ceil(recorded_bags * 1.05) OR length(trim(coalesce(override_reason, ''))) >= 10)
);

CREATE TABLE worker_advance (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), worker_id uuid NOT NULL REFERENCES worker(id),
  given_on date NOT NULL, amount numeric(10,2) NOT NULL CHECK (amount > 0), mode text NOT NULL CHECK (mode IN ('CASH','BANK')),
  reason text NOT NULL CHECK (length(trim(reason)) >= 3), given_by text NOT NULL, given_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE wage_sheet (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL REFERENCES plant(id),
  from_date date NOT NULL, to_date date NOT NULL, status text NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','APPROVED','PAID')),
  prepared_by text NOT NULL, prepared_at timestamptz NOT NULL DEFAULT now(), approved_by text, approved_at timestamptz, approval_note text,
  gross numeric(14,2) NOT NULL DEFAULT 0, net numeric(14,2) NOT NULL DEFAULT 0, pf_total numeric(12,2) NOT NULL DEFAULT 0, esi_total numeric(12,2) NOT NULL DEFAULT 0,
  CONSTRAINT wage_sheet_period CHECK (to_date >= from_date AND to_date - from_date <= 30),
  CONSTRAINT wage_sheet_checker CHECK (approved_by IS NULL OR approved_by <> prepared_by),
  CONSTRAINT wage_sheet_approved_shape CHECK ((status = 'DRAFT') = (approved_by IS NULL))
);

CREATE TABLE wage_line (
  sheet_id uuid NOT NULL REFERENCES wage_sheet(id) ON DELETE CASCADE, tenant_id uuid NOT NULL REFERENCES tenant(id), worker_id uuid NOT NULL REFERENCES worker(id),
  days numeric(5,1) NOT NULL, time_wages numeric(12,2) NOT NULL, piece_wages numeric(12,2) NOT NULL, gross numeric(12,2) NOT NULL,
  pf_employee numeric(10,2) NOT NULL, pf_employer numeric(10,2) NOT NULL, esi_employee numeric(10,2) NOT NULL, esi_employer numeric(10,2) NOT NULL,
  advance_recovered numeric(10,2) NOT NULL, net numeric(12,2) NOT NULL CHECK (net >= 0), below_minimum boolean NOT NULL, notes jsonb NOT NULL DEFAULT '[]',
  paid_mode text CHECK (paid_mode IN ('CASH','BANK')), paid_reference text, paid_on date, paid_by text,
  PRIMARY KEY (sheet_id, worker_id),
  CONSTRAINT wage_line_cash_limit CHECK (paid_mode IS DISTINCT FROM 'CASH' OR net <= 10000),
  CONSTRAINT wage_line_bank_reference CHECK (paid_mode IS DISTINCT FROM 'BANK' OR length(trim(coalesce(paid_reference, ''))) >= 6)
);

-- Periods of one plant's sheets never overlap.
CREATE OR REPLACE FUNCTION wage_sheet_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    IF OLD.status <> 'DRAFT' THEN RAISE EXCEPTION 'an approved wage sheet is never deleted' USING ERRCODE = 'check_violation'; END IF;
    RETURN OLD;
  END IF;
  IF EXISTS (SELECT 1 FROM wage_sheet s WHERE s.plant_id = NEW.plant_id AND s.id <> NEW.id AND daterange(s.from_date, s.to_date, '[]') && daterange(NEW.from_date, NEW.to_date, '[]')) THEN
    RAISE EXCEPTION 'wage sheet period overlaps another sheet' USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'UPDATE' AND OLD.status <> 'DRAFT'
     AND (NEW.from_date, NEW.to_date, NEW.prepared_by, NEW.approved_by, NEW.gross, NEW.net) IS DISTINCT FROM (OLD.from_date, OLD.to_date, OLD.prepared_by, OLD.approved_by, OLD.gross, OLD.net) THEN
    RAISE EXCEPTION 'an approved wage sheet is never changed' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER wage_sheet_guard BEFORE INSERT OR UPDATE OR DELETE ON wage_sheet FOR EACH ROW EXECUTE FUNCTION wage_sheet_guard();

-- Approved lines change only to record payment, once.
CREATE OR REPLACE FUNCTION wage_line_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE st text;
BEGIN
  SELECT status INTO st FROM wage_sheet WHERE id = coalesce(NEW.sheet_id, OLD.sheet_id);
  IF st IS NULL OR st = 'DRAFT' THEN RETURN coalesce(NEW, OLD); END IF;
  IF TG_OP <> 'UPDATE' OR OLD.paid_mode IS NOT NULL OR NEW.paid_mode IS NULL
     OR (NEW.worker_id, NEW.gross, NEW.net, NEW.days, NEW.advance_recovered) IS DISTINCT FROM (OLD.worker_id, OLD.gross, OLD.net, OLD.days, OLD.advance_recovered) THEN
    RAISE EXCEPTION 'an approved wage line changes only to record its payment, once' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER wage_line_guard BEFORE INSERT OR UPDATE OR DELETE ON wage_line FOR EACH ROW EXECUTE FUNCTION wage_line_guard();

-- Attendance and piece work of a period with an approved sheet are locked.
CREATE OR REPLACE FUNCTION labour_period_locked(p_plant uuid, p_date date) RETURNS boolean LANGUAGE sql STABLE AS $$
  SELECT EXISTS (SELECT 1 FROM wage_sheet s WHERE s.plant_id = p_plant AND s.status <> 'DRAFT' AND p_date BETWEEN s.from_date AND s.to_date)
$$;
CREATE OR REPLACE FUNCTION attendance_lock() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE r attendance := coalesce(NEW, OLD); plant uuid;
BEGIN
  SELECT plant_id INTO plant FROM worker WHERE id = r.worker_id;
  IF labour_period_locked(plant, r.work_date) OR (TG_OP = 'UPDATE' AND labour_period_locked(plant, OLD.work_date)) THEN
    RAISE EXCEPTION 'attendance for % is in an approved wage sheet', r.work_date USING ERRCODE = 'check_violation';
  END IF;
  RETURN coalesce(NEW, OLD);
END $$;
CREATE TRIGGER attendance_lock BEFORE INSERT OR UPDATE OR DELETE ON attendance FOR EACH ROW EXECUTE FUNCTION attendance_lock();
CREATE OR REPLACE FUNCTION piece_work_lock() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE r piece_work := coalesce(NEW, OLD);
BEGIN
  IF labour_period_locked(r.plant_id, r.work_date) OR (TG_OP = 'UPDATE' AND labour_period_locked(OLD.plant_id, OLD.work_date)) THEN
    RAISE EXCEPTION 'piece work for % is in an approved wage sheet', r.work_date USING ERRCODE = 'check_violation';
  END IF;
  RETURN coalesce(NEW, OLD);
END $$;
CREATE TRIGGER piece_work_lock BEFORE INSERT OR UPDATE OR DELETE ON piece_work FOR EACH ROW EXECUTE FUNCTION piece_work_lock();

-- Advances still to recover: given, less recovered in approved or paid sheets.
CREATE VIEW worker_advance_outstanding WITH (security_invoker = true) AS
  SELECT w.tenant_id, w.id AS worker_id,
         coalesce((SELECT sum(a.amount) FROM worker_advance a WHERE a.worker_id = w.id), 0)
       - coalesce((SELECT sum(l.advance_recovered) FROM wage_line l JOIN wage_sheet s ON s.id = l.sheet_id WHERE l.worker_id = w.id AND s.status <> 'DRAFT'), 0) AS outstanding
  FROM worker w;

SELECT apply_tenant_rls();

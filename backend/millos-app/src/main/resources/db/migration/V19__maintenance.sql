-- Maintenance: machines, hour meter readings, scheduled and statutory upkeep, breakdowns with downtime.
-- History (readings, completed work, closed breakdowns) is never edited or deleted.

CREATE TABLE machine (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid NOT NULL REFERENCES plant(id),
  code text NOT NULL, name text NOT NULL, kind text NOT NULL CHECK (kind IN ('PRECLEANER','DESTONER','HUSKER','SEPARATOR','WHITENER','POLISHER','GRADER','SORTER',
    'DRYER','BOILER','PARBOILING','ELEVATOR','CONVEYOR','GENERATOR','WEIGHBRIDGE','COMPRESSOR','OTHER')),
  line text, installed_on date, status text NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','RETIRED')),
  created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tenant_id, code)
);

CREATE TABLE machine_reading (
  id bigserial PRIMARY KEY, tenant_id uuid NOT NULL REFERENCES tenant(id), machine_id uuid NOT NULL REFERENCES machine(id),
  hours numeric(10,1) NOT NULL CHECK (hours >= 0), read_by text NOT NULL, read_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX machine_reading_latest ON machine_reading (machine_id, id DESC);

CREATE TABLE maintenance_task (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), machine_id uuid NOT NULL REFERENCES machine(id),
  title text NOT NULL CHECK (length(trim(title)) > 0), interval_days int CHECK (interval_days BETWEEN 1 AND 1825),
  interval_hours int CHECK (interval_hours BETWEEN 1 AND 100000), statutory boolean NOT NULL DEFAULT false,
  active boolean NOT NULL DEFAULT true, created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT maintenance_task_due_one_way CHECK (
    (statutory AND interval_days IS NULL AND interval_hours IS NULL) OR
    (NOT statutory AND (interval_days IS NULL) <> (interval_hours IS NULL)))
);

CREATE TABLE maintenance_done (
  id bigserial PRIMARY KEY, tenant_id uuid NOT NULL REFERENCES tenant(id), task_id uuid NOT NULL REFERENCES maintenance_task(id),
  done_on date NOT NULL, meter_hours numeric(10,1) CHECK (meter_hours >= 0), notes text, certificate_no text, certificate_valid_to date,
  cost_inr numeric(12,2) CHECK (cost_inr >= 0), done_by text NOT NULL, recorded_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX maintenance_done_latest ON maintenance_done (task_id, id DESC);

CREATE TABLE breakdown (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), machine_id uuid NOT NULL REFERENCES machine(id),
  severity text NOT NULL CHECK (severity IN ('STOPPED','DEGRADED')), description text NOT NULL CHECK (length(trim(description)) >= 5),
  started_at timestamptz NOT NULL, reported_by text NOT NULL, reported_at timestamptz NOT NULL DEFAULT now(),
  ended_at timestamptz, action text, cause text, cost_inr numeric(12,2) CHECK (cost_inr >= 0), closed_by text, downtime_minutes int,
  CONSTRAINT breakdown_closed_shape CHECK (
    (ended_at IS NULL AND action IS NULL AND closed_by IS NULL AND downtime_minutes IS NULL) OR
    (ended_at IS NOT NULL AND ended_at >= started_at AND length(trim(action)) >= 10 AND closed_by IS NOT NULL AND downtime_minutes >= 0))
);
CREATE INDEX breakdown_open ON breakdown (machine_id) WHERE ended_at IS NULL;
CREATE UNIQUE INDEX breakdown_one_open_per_machine ON breakdown (machine_id) WHERE ended_at IS NULL;

-- The hour meter only goes forward; readings are never changed.
CREATE OR REPLACE FUNCTION machine_reading_forward() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE prev numeric;
BEGIN
  IF TG_OP <> 'INSERT' THEN RAISE EXCEPTION 'hour meter readings are never changed' USING ERRCODE = 'check_violation'; END IF;
  SELECT hours INTO prev FROM machine_reading WHERE machine_id = NEW.machine_id ORDER BY id DESC LIMIT 1;
  IF prev IS NOT NULL AND NEW.hours < prev THEN
    RAISE EXCEPTION 'hour meter cannot go back (% h after % h)', NEW.hours, prev USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER machine_reading_forward BEFORE INSERT OR UPDATE OR DELETE ON machine_reading FOR EACH ROW EXECUTE FUNCTION machine_reading_forward();

-- Completed work is never changed; statutory work carries its certificate, valid after the work; work by running hours
-- carries the meter reading at the time.
CREATE OR REPLACE FUNCTION maintenance_done_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE t maintenance_task;
BEGIN
  IF TG_OP <> 'INSERT' THEN RAISE EXCEPTION 'completed maintenance is never changed' USING ERRCODE = 'check_violation'; END IF;
  SELECT * INTO t FROM maintenance_task WHERE id = NEW.task_id;
  IF t.statutory AND (length(trim(coalesce(NEW.certificate_no, ''))) = 0 OR NEW.certificate_valid_to IS NULL OR NEW.certificate_valid_to <= NEW.done_on) THEN
    RAISE EXCEPTION 'statutory work needs its certificate number and a validity after the work' USING ERRCODE = 'check_violation';
  END IF;
  IF t.interval_hours IS NOT NULL AND NEW.meter_hours IS NULL THEN
    RAISE EXCEPTION 'work by running hours needs the hour meter reading' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER maintenance_done_guard BEFORE INSERT OR UPDATE OR DELETE ON maintenance_done FOR EACH ROW EXECUTE FUNCTION maintenance_done_guard();

-- A breakdown is closed once and then never changed; it is never deleted.
CREATE OR REPLACE FUNCTION breakdown_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN RAISE EXCEPTION 'a breakdown is never deleted' USING ERRCODE = 'check_violation'; END IF;
  IF OLD.ended_at IS NOT NULL OR NEW.ended_at IS NULL
     OR (NEW.machine_id, NEW.severity, NEW.description, NEW.started_at, NEW.reported_by) IS DISTINCT FROM (OLD.machine_id, OLD.severity, OLD.description, OLD.started_at, OLD.reported_by) THEN
    RAISE EXCEPTION 'a breakdown is closed once and then never changed' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER breakdown_guard BEFORE UPDATE OR DELETE ON breakdown FOR EACH ROW EXECUTE FUNCTION breakdown_guard();

SELECT apply_tenant_rls();

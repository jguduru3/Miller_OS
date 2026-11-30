-- Data imported from a spreadsheet: one record per import (what, how many rows, which file, who), never changed.
CREATE TABLE import_batch (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), plant_id uuid REFERENCES plant(id),
  kind text NOT NULL CHECK (kind IN ('PARTIES','CUSTOMERS','WORKERS','OPENING_STOCK')), rows int NOT NULL CHECK (rows > 0),
  file_name text, imported_by text NOT NULL, imported_at timestamptz NOT NULL DEFAULT now()
);
CREATE TRIGGER import_batch_append_only BEFORE UPDATE OR DELETE ON import_batch FOR EACH ROW EXECUTE FUNCTION forbid_mutation();
SELECT apply_tenant_rls();

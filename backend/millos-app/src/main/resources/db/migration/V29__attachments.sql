-- Attachments: the file stays on the device that captured it (the mill's choice: images are not uploaded); the database
-- keeps what it is, what it belongs to, its key numbers, a SHA-256 fingerprint to prove a copy is the original, and
-- which device holds it. Never changed; removed only with a reason.
CREATE TABLE attachment (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id uuid NOT NULL REFERENCES tenant(id),
  record_type text NOT NULL CHECK (record_type IN ('GATE_TOKEN','PURCHASE_BILL','INVOICE','MACHINE','CMR_ACK','PARTY','WORKER','OTHER')),
  record_id text NOT NULL CHECK (length(record_id) BETWEEN 1 AND 80),
  title text NOT NULL CHECK (length(trim(title)) BETWEEN 2 AND 120),
  file_name text NOT NULL, mime_type text NOT NULL CHECK (mime_type ~ '^(image/(jpeg|png|webp)|application/pdf)$'),
  size_bytes integer NOT NULL CHECK (size_bytes > 0 AND size_bytes <= 20000000),
  sha256 text NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),
  doc_no text, doc_date date, valid_until date, amount_inr numeric(14,2) CHECK (amount_inr IS NULL OR amount_inr >= 0), note text,
  stored_on text NOT NULL DEFAULT 'DEVICE' CHECK (stored_on IN ('DEVICE')),
  device_id text NOT NULL CHECK (length(device_id) BETWEEN 8 AND 64), device_label text,
  created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
  removed_at timestamptz, removed_by text, removed_reason text,
  CHECK ((removed_at IS NULL) = (removed_by IS NULL) AND (removed_at IS NULL OR length(trim(coalesce(removed_reason,''))) >= 5))
);
CREATE INDEX attachment_record ON attachment(tenant_id, record_type, record_id);

-- Only the removal can be recorded, once; nothing else changes and nothing is deleted.
CREATE FUNCTION attachment_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN RAISE EXCEPTION 'Attachments are never deleted; remove one with a reason'; END IF;
  IF OLD.removed_at IS NOT NULL THEN RAISE EXCEPTION 'This attachment was already removed'; END IF;
  IF (to_jsonb(NEW) - 'removed_at' - 'removed_by' - 'removed_reason') <> (to_jsonb(OLD) - 'removed_at' - 'removed_by' - 'removed_reason') THEN
    RAISE EXCEPTION 'An attachment does not change; add a new one';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER attachment_guard BEFORE UPDATE OR DELETE ON attachment FOR EACH ROW EXECUTE FUNCTION attachment_guard();
SELECT apply_tenant_rls();

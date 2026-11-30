-- Tamper-evident audit trail, transactional outbox (feeds Pub/Sub, BigQuery and AI), offline sync receipts.
CREATE TABLE audit_log (
  tenant_id uuid NOT NULL REFERENCES tenant(id), seq bigint NOT NULL, actor text NOT NULL, action text NOT NULL, reference text,
  before_value text, after_value text, reason text, created_at timestamptz NOT NULL DEFAULT now(), prev_hash text NOT NULL, hash text NOT NULL,
  PRIMARY KEY (tenant_id, seq)
);
CREATE TRIGGER audit_log_immutable BEFORE UPDATE OR DELETE ON audit_log FOR EACH ROW EXECUTE FUNCTION forbid_mutation();

CREATE OR REPLACE FUNCTION audit_hash(p_tenant uuid, p_seq bigint, p_actor text, p_action text, p_ref text, p_before text, p_after text,
  p_reason text, p_at timestamptz, p_prev text) RETURNS text LANGUAGE sql IMMUTABLE AS $$
  SELECT encode(digest(concat_ws(chr(31), p_tenant::text, p_seq::text, p_actor, p_action, coalesce(p_ref,'∅'), coalesce(p_before,'∅'),
    coalesce(p_after,'∅'), coalesce(p_reason,'∅'), to_char(p_at AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"'), p_prev), 'sha256'), 'hex') $$;

CREATE OR REPLACE FUNCTION audit_append(p_actor text, p_action text, p_ref text, p_before text, p_after text, p_reason text) RETURNS bigint
LANGUAGE plpgsql AS $$
DECLARE t uuid := current_tenant(); last record; s bigint; prev text; ts timestamptz := clock_timestamp();
BEGIN
  IF t IS NULL THEN RAISE EXCEPTION 'no tenant context'; END IF;
  IF p_action ~ '(manual|override|delete|reopen|adjust|cancel|reject)' AND length(trim(coalesce(p_reason,''))) = 0 THEN
    RAISE EXCEPTION 'action % needs a reason', p_action USING ERRCODE = 'check_violation';
  END IF;
  PERFORM pg_advisory_xact_lock(hashtext('audit:' || t::text));
  SELECT seq, hash INTO last FROM audit_log WHERE tenant_id = t ORDER BY seq DESC LIMIT 1;
  s := coalesce(last.seq, 0) + 1; prev := coalesce(last.hash, 'GENESIS');
  INSERT INTO audit_log(tenant_id, seq, actor, action, reference, before_value, after_value, reason, created_at, prev_hash, hash)
  VALUES (t, s, p_actor, p_action, p_ref, p_before, p_after, p_reason, ts, prev, audit_hash(t, s, p_actor, p_action, p_ref, p_before, p_after, p_reason, ts, prev));
  RETURN s;
END $$;

-- Returns the first sequence number whose hash or link does not verify, or NULL when the chain is intact.
CREATE OR REPLACE FUNCTION audit_verify(p_tenant uuid) RETURNS bigint LANGUAGE plpgsql STABLE AS $$
DECLARE r record; prev text := 'GENESIS';
BEGIN
  FOR r IN SELECT * FROM audit_log WHERE tenant_id = p_tenant ORDER BY seq LOOP
    IF r.prev_hash <> prev OR r.hash <> audit_hash(r.tenant_id, r.seq, r.actor, r.action, r.reference, r.before_value, r.after_value, r.reason, r.created_at, r.prev_hash) THEN
      RETURN r.seq;
    END IF;
    prev := r.hash;
  END LOOP;
  RETURN NULL;
END $$;

CREATE TABLE outbox_event (
  id bigserial PRIMARY KEY, tenant_id uuid NOT NULL, aggregate_ref text NOT NULL, event_type text NOT NULL, payload jsonb NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(), published_at timestamptz
);
CREATE INDEX outbox_unpublished ON outbox_event (id) WHERE published_at IS NULL;

CREATE OR REPLACE FUNCTION emit_outbox() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  INSERT INTO outbox_event(tenant_id, aggregate_ref, event_type, payload)
  VALUES (NEW.tenant_id, TG_ARGV[1] || ':' || coalesce(to_jsonb(NEW) ->> TG_ARGV[2], '?'), TG_ARGV[0], to_jsonb(NEW));
  RETURN NEW;
END $$;
CREATE TRIGGER stock_ledger_outbox AFTER INSERT ON stock_ledger FOR EACH ROW EXECUTE FUNCTION emit_outbox('stock.moved','stock','item');
CREATE TRIGGER weighment_outbox AFTER INSERT ON weighment FOR EACH ROW EXECUTE FUNCTION emit_outbox('weighment.recorded','token','token_id');
CREATE TRIGGER gate_event_outbox AFTER INSERT ON gate_event FOR EACH ROW EXECUTE FUNCTION emit_outbox('gate.event','token','token_id');
CREATE TRIGGER qc_test_outbox AFTER INSERT ON qc_test FOR EACH ROW EXECUTE FUNCTION emit_outbox('qc.tested','qc','report_no');
CREATE TRIGGER cmr_ack_outbox AFTER INSERT ON cmr_ack FOR EACH ROW EXECUTE FUNCTION emit_outbox('cmr.delivered','cmr','ack_no');

CREATE TABLE sync_receipt (tenant_id uuid NOT NULL REFERENCES tenant(id), idempotency_key text NOT NULL, aggregate_ref text NOT NULL,
  received_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY (tenant_id, idempotency_key));

-- true the first time a device command is seen; false on replay (exactly-once application).
CREATE OR REPLACE FUNCTION sync_claim(p_key text, p_ref text) RETURNS boolean LANGUAGE plpgsql AS $$
BEGIN
  INSERT INTO sync_receipt(tenant_id, idempotency_key, aggregate_ref) VALUES (current_tenant(), p_key, p_ref) ON CONFLICT DO NOTHING;
  RETURN FOUND;
END $$;
SELECT apply_tenant_rls();

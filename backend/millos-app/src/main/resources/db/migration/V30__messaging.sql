-- WhatsApp/SMS through the mill's own provider account. The API key is stored encrypted (AES-256-GCM, server key in the
-- secret manager), never returned; only its last four characters are kept in clear to recognise it.
CREATE TABLE messaging_config (
  tenant_id uuid PRIMARY KEY REFERENCES tenant(id),
  provider text NOT NULL CHECK (provider IN ('WHATSAPP_CLOUD','MSG91')),
  enabled boolean NOT NULL DEFAULT false,
  sender_id text,                                  -- WhatsApp phone number ID, or the MSG91 sender
  template text NOT NULL CHECK (length(trim(template)) BETWEEN 1 AND 120),   -- approved WhatsApp template name, or MSG91 DLT template id
  language text NOT NULL DEFAULT 'en',
  recipients text[] NOT NULL CHECK (cardinality(recipients) BETWEEN 1 AND 10),
  daily_at time NOT NULL DEFAULT '20:00',
  key_cipher bytea, key_hint text,
  updated_by text NOT NULL, updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE message_log (
  id bigserial PRIMARY KEY, tenant_id uuid NOT NULL REFERENCES tenant(id),
  kind text NOT NULL CHECK (kind IN ('TEST','DAILY','ALERT')), provider text NOT NULL, recipient text NOT NULL,
  status text NOT NULL CHECK (status IN ('SENT','FAILED')), http_status int, provider_ref text, error text,
  text_sent text NOT NULL, sent_by text NOT NULL, sent_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX message_log_recent ON message_log(tenant_id, sent_at DESC);
CREATE TRIGGER message_log_append_only BEFORE UPDATE OR DELETE ON message_log FOR EACH ROW EXECUTE FUNCTION forbid_mutation();
SELECT apply_tenant_rls();

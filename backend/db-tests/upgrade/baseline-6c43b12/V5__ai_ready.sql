-- AI readiness: point-in-time feature snapshots, model predictions with feedback, and document embeddings.
-- Embeddings are stored as real[] here; on Cloud SQL enable the 'vector' extension and migrate to vector(768) (see docs/ai.md).
CREATE TABLE ai_feature_snapshot (id bigserial PRIMARY KEY, tenant_id uuid NOT NULL REFERENCES tenant(id), subject_type text NOT NULL, subject_ref text NOT NULL,
  feature_set text NOT NULL, features jsonb NOT NULL, as_of timestamptz NOT NULL, created_at timestamptz NOT NULL DEFAULT now());
CREATE INDEX ai_feature_lookup ON ai_feature_snapshot (tenant_id, feature_set, subject_ref, as_of DESC);
CREATE TABLE ai_prediction (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), tenant_id uuid NOT NULL REFERENCES tenant(id), model text NOT NULL, model_version text NOT NULL,
  subject_type text NOT NULL, subject_ref text NOT NULL, prediction jsonb NOT NULL, confidence numeric(5,4), explanation jsonb,
  created_at timestamptz NOT NULL DEFAULT now(), feedback text CHECK (feedback IN ('CORRECT','INCORRECT','IGNORED')), feedback_at timestamptz);
CREATE TABLE document_embedding (id bigserial PRIMARY KEY, tenant_id uuid NOT NULL REFERENCES tenant(id), source_ref text NOT NULL, chunk int NOT NULL,
  content text NOT NULL, embedding real[] NOT NULL, model text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), UNIQUE (tenant_id, source_ref, chunk));
SELECT apply_tenant_rls();

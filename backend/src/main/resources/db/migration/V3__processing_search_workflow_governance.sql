-- =====================================================================
-- V3: Processing (outbox, jobs), search projection, workflow,
-- audit, retention / legal hold, notifications.
-- =====================================================================

CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- Transactional outbox: events are written in the same transaction as
-- the authoritative change, then relayed to Kafka (or in-process bus).
CREATE TABLE outbox_events (
  id              UUID PRIMARY KEY,
  tenant_id       UUID,
  topic           VARCHAR(200) NOT NULL,
  event_key       VARCHAR(200),
  payload         JSONB NOT NULL,
  schema_version  INT NOT NULL DEFAULT 1,
  created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  available_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  published_at    TIMESTAMPTZ,
  attempts        INT NOT NULL DEFAULT 0,
  last_error      TEXT
);
CREATE INDEX idx_outbox_pending ON outbox_events (available_at) WHERE published_at IS NULL;

-- Idempotent consumers: one row per (consumer, event).
CREATE TABLE processed_events (
  consumer      VARCHAR(100) NOT NULL,
  event_id      UUID NOT NULL,
  processed_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  PRIMARY KEY (consumer, event_id)
);

CREATE TABLE processing_jobs (
  id            UUID PRIMARY KEY,
  tenant_id     UUID NOT NULL REFERENCES tenants(id),
  document_id   UUID NOT NULL,
  version_id    UUID NOT NULL,
  job_type      VARCHAR(40) NOT NULL,
  status        VARCHAR(20) NOT NULL,
  attempts      INT NOT NULL DEFAULT 0,
  max_attempts  INT NOT NULL DEFAULT 5,
  last_error    TEXT,
  result        JSONB,
  created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  started_at    TIMESTAMPTZ,
  finished_at   TIMESTAMPTZ,
  updated_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE (version_id, job_type),
  FOREIGN KEY (tenant_id, version_id) REFERENCES document_versions(tenant_id, id),
  CONSTRAINT chk_job_type CHECK (job_type IN ('SECURITY_SCAN','EXTRACT','OCR','THUMBNAIL','PREVIEW','TRANSCODE','TRANSCRIBE','INDEX')),
  CONSTRAINT chk_job_status CHECK (status IN ('PENDING','RUNNING','SUCCEEDED','FAILED','DEAD','SKIPPED'))
);
CREATE INDEX idx_jobs_status ON processing_jobs (tenant_id, status, updated_at DESC);
CREATE INDEX idx_jobs_document ON processing_jobs (tenant_id, document_id);

-- Search projection (PostgreSQL full-text adapter). Rebuildable from authoritative tables.
CREATE TABLE search_documents (
  document_id     UUID PRIMARY KEY,
  tenant_id       UUID NOT NULL REFERENCES tenants(id),
  name            VARCHAR(500) NOT NULL,
  description     TEXT,
  tags_text       TEXT,
  metadata_text   TEXT,
  content_text    TEXT,
  indexed_version INT NOT NULL,
  indexed_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  tsv             TSVECTOR GENERATED ALWAYS AS (
                    setweight(to_tsvector('english'::regconfig, coalesce(name, '')), 'A') ||
                    setweight(to_tsvector('english'::regconfig, coalesce(tags_text, '')), 'B') ||
                    setweight(to_tsvector('english'::regconfig, coalesce(description, '') || ' ' || coalesce(metadata_text, '')), 'C') ||
                    setweight(to_tsvector('english'::regconfig, coalesce(content_text, '')), 'D')
                  ) STORED
);
CREATE INDEX idx_search_documents_tsv ON search_documents USING GIN (tsv);
CREATE INDEX idx_search_documents_tenant ON search_documents (tenant_id);
CREATE INDEX idx_documents_name_trgm ON documents USING GIN (lower(name) gin_trgm_ops);

-- Workflow
CREATE TABLE workflow_definitions (
  id           UUID PRIMARY KEY,
  tenant_id    UUID NOT NULL REFERENCES tenants(id),
  name         VARCHAR(200) NOT NULL,
  description  VARCHAR(1000),
  steps        JSONB NOT NULL,
  active       BOOLEAN NOT NULL DEFAULT TRUE,
  created_by   UUID NOT NULL REFERENCES users(id),
  created_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE (tenant_id, id),
  UNIQUE (tenant_id, name)
);

CREATE TABLE workflow_instances (
  id             UUID PRIMARY KEY,
  tenant_id      UUID NOT NULL REFERENCES tenants(id),
  definition_id  UUID NOT NULL,
  document_id    UUID NOT NULL,
  version_id     UUID,
  status         VARCHAR(20) NOT NULL,
  current_step   INT NOT NULL DEFAULT 0,
  started_by     UUID NOT NULL REFERENCES users(id),
  started_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  completed_at   TIMESTAMPTZ,
  UNIQUE (tenant_id, id),
  FOREIGN KEY (tenant_id, definition_id) REFERENCES workflow_definitions(tenant_id, id),
  FOREIGN KEY (tenant_id, document_id) REFERENCES documents(tenant_id, id),
  CONSTRAINT chk_wf_instance_status CHECK (status IN ('IN_PROGRESS','APPROVED','REJECTED','CANCELLED'))
);
CREATE UNIQUE INDEX ux_wf_active_per_document ON workflow_instances (document_id) WHERE status = 'IN_PROGRESS';

CREATE TABLE workflow_tasks (
  id             UUID PRIMARY KEY,
  tenant_id      UUID NOT NULL REFERENCES tenants(id),
  instance_id    UUID NOT NULL,
  step_index     INT NOT NULL,
  step_name      VARCHAR(200) NOT NULL,
  assignee_type  VARCHAR(20) NOT NULL,
  assignee_id    UUID NOT NULL,
  status         VARCHAR(20) NOT NULL,
  due_at         TIMESTAMPTZ,
  decided_by     UUID REFERENCES users(id),
  decided_at     TIMESTAMPTZ,
  comment        VARCHAR(2000),
  created_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  FOREIGN KEY (tenant_id, instance_id) REFERENCES workflow_instances(tenant_id, id),
  CONSTRAINT chk_wf_task_status CHECK (status IN ('PENDING','APPROVED','REJECTED','CANCELLED')),
  CONSTRAINT chk_wf_assignee CHECK (assignee_type IN ('USER','ROLE','DEPARTMENT'))
);
CREATE INDEX idx_wf_tasks_assignee ON workflow_tasks (tenant_id, assignee_type, assignee_id, status);
CREATE INDEX idx_wf_tasks_instance ON workflow_tasks (instance_id, step_index);

-- Audit: append-only, time partitioned.
CREATE TABLE audit_events (
  id              UUID NOT NULL,
  tenant_id       UUID NOT NULL,
  occurred_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  actor_id        UUID,
  actor_name      VARCHAR(200),
  action          VARCHAR(80) NOT NULL,
  resource_type   VARCHAR(40) NOT NULL,
  resource_id     UUID,
  document_id     UUID,
  outcome         VARCHAR(20) NOT NULL DEFAULT 'SUCCESS',
  details         JSONB NOT NULL DEFAULT '{}'::jsonb,
  client_ip       VARCHAR(64),
  user_agent      VARCHAR(500),
  correlation_id  VARCHAR(100),
  PRIMARY KEY (occurred_at, id)
) PARTITION BY RANGE (occurred_at);

CREATE INDEX idx_audit_tenant_time ON audit_events (tenant_id, occurred_at DESC, id DESC);
CREATE INDEX idx_audit_document ON audit_events (tenant_id, document_id, occurred_at DESC) WHERE document_id IS NOT NULL;
CREATE INDEX idx_audit_actor ON audit_events (tenant_id, actor_id, occurred_at DESC);

DO $$
DECLARE
  start_month DATE := DATE '2026-01-01';
  m DATE;
BEGIN
  FOR i IN 0..35 LOOP
    m := (start_month + (i || ' months')::interval)::date;
    EXECUTE format(
      'CREATE TABLE IF NOT EXISTS %I PARTITION OF audit_events FOR VALUES FROM (%L) TO (%L)',
      'audit_events_' || to_char(m, 'YYYY_MM'), m, (m + interval '1 month')::date);
  END LOOP;
END $$;
CREATE TABLE audit_events_default PARTITION OF audit_events DEFAULT;

-- Creates the partition for a given month; invoked by the scheduled maintenance job.
CREATE OR REPLACE FUNCTION ensure_audit_partition(p_month DATE) RETURNS VOID AS $$
DECLARE
  m DATE := date_trunc('month', p_month)::date;
BEGIN
  EXECUTE format(
    'CREATE TABLE IF NOT EXISTS %I PARTITION OF audit_events FOR VALUES FROM (%L) TO (%L)',
    'audit_events_' || to_char(m, 'YYYY_MM'), m, (m + interval '1 month')::date);
END $$ LANGUAGE plpgsql;

-- Append-only enforcement.
CREATE OR REPLACE FUNCTION audit_events_immutable() RETURNS TRIGGER AS $$
BEGIN
  RAISE EXCEPTION 'audit_events is append-only';
END $$ LANGUAGE plpgsql;
CREATE TRIGGER trg_audit_no_update BEFORE UPDATE ON audit_events
  FOR EACH ROW EXECUTE FUNCTION audit_events_immutable();

-- Retention and legal hold.
CREATE TABLE retention_policies (
  id              UUID PRIMARY KEY,
  tenant_id       UUID NOT NULL REFERENCES tenants(id),
  name            VARCHAR(200) NOT NULL,
  description     VARCHAR(1000),
  retention_days  INT NOT NULL CHECK (retention_days > 0),
  trigger_event   VARCHAR(20) NOT NULL DEFAULT 'CREATED',
  disposition     VARCHAR(20) NOT NULL,
  created_by      UUID NOT NULL REFERENCES users(id),
  created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE (tenant_id, id),
  UNIQUE (tenant_id, name),
  CONSTRAINT chk_retention_trigger CHECK (trigger_event IN ('CREATED','MODIFIED')),
  CONSTRAINT chk_retention_disposition CHECK (disposition IN ('DELETE','ARCHIVE','REVIEW'))
);

ALTER TABLE documents
  ADD CONSTRAINT fk_documents_retention
  FOREIGN KEY (tenant_id, retention_policy_id) REFERENCES retention_policies(tenant_id, id);

CREATE TABLE legal_holds (
  id           UUID PRIMARY KEY,
  tenant_id    UUID NOT NULL REFERENCES tenants(id),
  name         VARCHAR(200) NOT NULL,
  reason       VARCHAR(2000),
  matter_ref   VARCHAR(200),
  status       VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
  created_by   UUID NOT NULL REFERENCES users(id),
  created_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  released_by  UUID REFERENCES users(id),
  released_at  TIMESTAMPTZ,
  UNIQUE (tenant_id, id),
  CONSTRAINT chk_hold_status CHECK (status IN ('ACTIVE','RELEASED'))
);

CREATE TABLE legal_hold_documents (
  tenant_id    UUID NOT NULL,
  hold_id      UUID NOT NULL,
  document_id  UUID NOT NULL,
  added_by     UUID NOT NULL REFERENCES users(id),
  added_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  PRIMARY KEY (hold_id, document_id),
  FOREIGN KEY (tenant_id, hold_id) REFERENCES legal_holds(tenant_id, id),
  FOREIGN KEY (tenant_id, document_id) REFERENCES documents(tenant_id, id)
);
CREATE INDEX idx_hold_docs_document ON legal_hold_documents (tenant_id, document_id);

-- Notifications (in-app; e-mail delivery is optional).
CREATE TABLE notifications (
  id          UUID PRIMARY KEY,
  tenant_id   UUID NOT NULL REFERENCES tenants(id),
  user_id     UUID NOT NULL REFERENCES users(id),
  type        VARCHAR(50) NOT NULL,
  title       VARCHAR(300) NOT NULL,
  body        VARCHAR(2000),
  link        VARCHAR(500),
  created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  read_at     TIMESTAMPTZ
);
CREATE INDEX idx_notifications_user ON notifications (tenant_id, user_id, created_at DESC);
CREATE INDEX idx_notifications_unread ON notifications (tenant_id, user_id) WHERE read_at IS NULL;

-- Cluster-wide lock for scheduled jobs (only one instance runs each job at a time).
CREATE TABLE scheduler_locks (
  name          VARCHAR(100) PRIMARY KEY,
  locked_until  TIMESTAMPTZ NOT NULL,
  locked_by     VARCHAR(200) NOT NULL
);

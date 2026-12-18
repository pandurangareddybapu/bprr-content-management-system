-- =====================================================================
-- V1: Platform core - tenants, users, memberships, departments, RBAC
-- PostgreSQL is the authoritative store for transactional metadata.
-- =====================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE tenants (
  id                   UUID PRIMARY KEY,
  name                 VARCHAR(200) NOT NULL,
  slug                 VARCHAR(100) NOT NULL UNIQUE,
  status               VARCHAR(30)  NOT NULL DEFAULT 'ACTIVE',
  storage_quota_bytes  BIGINT,
  settings             JSONB        NOT NULL DEFAULT '{}'::jsonb,
  created_at           TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
  updated_at           TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
  CONSTRAINT chk_tenants_status CHECK (status IN ('ACTIVE','SUSPENDED','DECOMMISSIONED'))
);

-- Identity may be federated to Keycloak (external_id = OIDC subject).
CREATE TABLE users (
  id              UUID PRIMARY KEY,
  username        VARCHAR(150) NOT NULL,
  email           VARCHAR(320),
  display_name    VARCHAR(200) NOT NULL,
  password_hash   VARCHAR(200),
  external_id     VARCHAR(255),
  status          VARCHAR(30)  NOT NULL DEFAULT 'ACTIVE',
  platform_admin  BOOLEAN      NOT NULL DEFAULT FALSE,
  created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
  last_login_at   TIMESTAMPTZ,
  CONSTRAINT chk_users_status CHECK (status IN ('ACTIVE','DISABLED'))
);
CREATE UNIQUE INDEX ux_users_username ON users (lower(username));
CREATE UNIQUE INDEX ux_users_external_id ON users (external_id) WHERE external_id IS NOT NULL;
CREATE INDEX idx_users_email ON users (lower(email));

CREATE TABLE departments (
  id          UUID PRIMARY KEY,
  tenant_id   UUID NOT NULL REFERENCES tenants(id),
  parent_id   UUID,
  name        VARCHAR(200) NOT NULL,
  created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE (tenant_id, id),
  FOREIGN KEY (tenant_id, parent_id) REFERENCES departments(tenant_id, id)
);
CREATE UNIQUE INDEX ux_departments_name ON departments (tenant_id, lower(name));

CREATE TABLE tenant_memberships (
  tenant_id      UUID NOT NULL REFERENCES tenants(id),
  user_id        UUID NOT NULL REFERENCES users(id),
  department_id  UUID,
  status         VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
  created_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  PRIMARY KEY (tenant_id, user_id),
  FOREIGN KEY (tenant_id, department_id) REFERENCES departments(tenant_id, id),
  CONSTRAINT chk_membership_status CHECK (status IN ('ACTIVE','SUSPENDED'))
);
CREATE INDEX idx_memberships_user ON tenant_memberships (user_id);

-- Permission catalog (global) and tenant-scoped roles.
CREATE TABLE permissions (
  code         VARCHAR(80) PRIMARY KEY,
  description  VARCHAR(300) NOT NULL
);

CREATE TABLE roles (
  id           UUID PRIMARY KEY,
  tenant_id    UUID NOT NULL REFERENCES tenants(id),
  name         VARCHAR(100) NOT NULL,
  description  VARCHAR(300),
  system_role  BOOLEAN NOT NULL DEFAULT FALSE,
  created_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE (tenant_id, id),
  UNIQUE (tenant_id, name)
);

CREATE TABLE role_permissions (
  role_id          UUID NOT NULL REFERENCES roles(id) ON DELETE CASCADE,
  permission_code  VARCHAR(80) NOT NULL REFERENCES permissions(code),
  PRIMARY KEY (role_id, permission_code)
);

CREATE TABLE membership_roles (
  tenant_id  UUID NOT NULL,
  user_id    UUID NOT NULL,
  role_id    UUID NOT NULL,
  PRIMARY KEY (tenant_id, user_id, role_id),
  FOREIGN KEY (tenant_id, user_id) REFERENCES tenant_memberships(tenant_id, user_id) ON DELETE CASCADE,
  FOREIGN KEY (tenant_id, role_id) REFERENCES roles(tenant_id, id) ON DELETE CASCADE
);

INSERT INTO permissions (code, description) VALUES
  ('TENANT_ADMIN',        'Full administration of the tenant (implies every permission)'),
  ('USER_MANAGE',         'Manage users, memberships, departments and roles'),
  ('DOCUMENT_CREATE',     'Create folders and upload documents'),
  ('DOCUMENT_READ_ALL',   'Read every document in the tenant regardless of ACL (records/compliance)'),
  ('DOCUMENT_SHARE_EXTERNAL', 'Create external (public link) shares'),
  ('WORKFLOW_MANAGE',     'Create and manage workflow definitions'),
  ('AUDIT_READ',          'Read and export tenant audit trail'),
  ('RETENTION_MANAGE',    'Manage retention policies and legal holds'),
  ('METADATA_MANAGE',     'Manage metadata schemas'),
  ('PROCESSING_MANAGE',   'Operate processing jobs, retries and reindexing');

-- Idempotency-Key storage for retried POST operations.
CREATE TABLE idempotency_keys (
  tenant_id        UUID NOT NULL,
  user_id          UUID NOT NULL,
  idem_key         VARCHAR(200) NOT NULL,
  request_hash     VARCHAR(64) NOT NULL,
  status           VARCHAR(20) NOT NULL,
  response_status  INT,
  response_body    TEXT,
  response_type    VARCHAR(200),
  created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  PRIMARY KEY (tenant_id, user_id, idem_key)
);
CREATE INDEX idx_idempotency_created ON idempotency_keys (created_at);

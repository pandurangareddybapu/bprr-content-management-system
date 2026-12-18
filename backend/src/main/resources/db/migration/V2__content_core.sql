-- =====================================================================
-- V2: Content core - folders, storage objects, documents, versions,
-- renditions, metadata, tags, ACLs, comments, shares, uploads.
-- Every tenant-owned relationship uses tenant-safe composite FKs.
-- =====================================================================

CREATE TABLE folders (
  id             UUID PRIMARY KEY,
  tenant_id      UUID NOT NULL REFERENCES tenants(id),
  parent_id      UUID,
  name           VARCHAR(500) NOT NULL,
  owner_id       UUID NOT NULL REFERENCES users(id),
  department_id  UUID,
  inherit_acl    BOOLEAN NOT NULL DEFAULT TRUE,
  -- ids whose ACL entries apply to this folder: itself + ancestors up to an inheritance break
  acl_path       UUID[] NOT NULL DEFAULT '{}',
  -- full ancestor chain (root first), used for subtree operations
  ancestor_ids   UUID[] NOT NULL DEFAULT '{}',
  row_version    BIGINT NOT NULL DEFAULT 0,
  created_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  deleted_at     TIMESTAMPTZ,
  UNIQUE (tenant_id, id),
  FOREIGN KEY (tenant_id, parent_id) REFERENCES folders(tenant_id, id),
  FOREIGN KEY (tenant_id, department_id) REFERENCES departments(tenant_id, id)
);
CREATE INDEX idx_folders_parent ON folders (tenant_id, parent_id);
CREATE UNIQUE INDEX ux_folders_sibling_name ON folders
  (tenant_id, COALESCE(parent_id, '00000000-0000-0000-0000-000000000000'::uuid), lower(name))
  WHERE deleted_at IS NULL;
CREATE INDEX idx_folders_ancestors ON folders USING GIN (ancestor_ids);

CREATE TABLE storage_objects (
  id                UUID PRIMARY KEY,
  tenant_id         UUID NOT NULL REFERENCES tenants(id),
  storage_provider  VARCHAR(50)  NOT NULL,
  bucket            VARCHAR(255) NOT NULL,
  object_key        VARCHAR(1024) NOT NULL,
  checksum_sha256   VARCHAR(64),
  file_size         BIGINT NOT NULL,
  content_type      VARCHAR(255),
  encryption        VARCHAR(50),
  state             VARCHAR(30) NOT NULL,
  created_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  deleted_at        TIMESTAMPTZ,
  UNIQUE (tenant_id, id),
  UNIQUE (storage_provider, bucket, object_key),
  CONSTRAINT chk_storage_state CHECK (state IN ('STAGING','QUARANTINED','ACTIVE','REJECTED','DELETED'))
);
CREATE INDEX idx_storage_objects_tenant ON storage_objects (tenant_id, state);

CREATE TABLE documents (
  id                   UUID PRIMARY KEY,
  tenant_id            UUID NOT NULL REFERENCES tenants(id),
  folder_id            UUID,
  name                 VARCHAR(500) NOT NULL,
  description          TEXT,
  mime_type            VARCHAR(255),
  content_category     VARCHAR(20) NOT NULL DEFAULT 'DOCUMENT',
  current_version_id   UUID,
  current_version_no   INT NOT NULL DEFAULT 0,
  size_bytes           BIGINT NOT NULL DEFAULT 0,
  status               VARCHAR(40) NOT NULL,
  owner_id             UUID NOT NULL REFERENCES users(id),
  department_id        UUID,
  created_by           UUID NOT NULL REFERENCES users(id),
  updated_by           UUID REFERENCES users(id),
  checked_out_by       UUID REFERENCES users(id),
  checked_out_at       TIMESTAMPTZ,
  inherit_acl          BOOLEAN NOT NULL DEFAULT TRUE,
  acl_path             UUID[] NOT NULL DEFAULT '{}',
  retention_policy_id  UUID,
  retain_until         TIMESTAMPTZ,
  legal_hold_count     INT NOT NULL DEFAULT 0,
  row_version          BIGINT NOT NULL DEFAULT 0,
  created_at           TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at           TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  deleted_at           TIMESTAMPTZ,
  purged_at            TIMESTAMPTZ,
  UNIQUE (tenant_id, id),
  FOREIGN KEY (tenant_id, folder_id) REFERENCES folders(tenant_id, id),
  FOREIGN KEY (tenant_id, department_id) REFERENCES departments(tenant_id, id),
  CONSTRAINT chk_documents_status CHECK (status IN
    ('UPLOADING','PROCESSING','ACTIVE','IN_REVIEW','APPROVED','REJECTED','ARCHIVED','QUARANTINED','DELETED')),
  CONSTRAINT chk_documents_category CHECK (content_category IN ('DOCUMENT','IMAGE','AUDIO','VIDEO','ARCHIVE','OTHER'))
);
CREATE INDEX idx_documents_tenant_folder ON documents (tenant_id, folder_id, created_at DESC);
CREATE INDEX idx_documents_owner ON documents (tenant_id, owner_id, updated_at DESC);
CREATE INDEX idx_documents_category ON documents (tenant_id, content_category, created_at DESC) WHERE deleted_at IS NULL;
CREATE INDEX idx_documents_acl_path ON documents USING GIN (acl_path);
CREATE INDEX idx_documents_retention ON documents (retain_until) WHERE retain_until IS NOT NULL AND deleted_at IS NULL;
CREATE INDEX idx_documents_deleted ON documents (tenant_id, deleted_at) WHERE deleted_at IS NOT NULL;

CREATE TABLE document_versions (
  id                 UUID PRIMARY KEY,
  tenant_id          UUID NOT NULL REFERENCES tenants(id),
  document_id        UUID NOT NULL,
  version_number     INT NOT NULL,
  storage_object_id  UUID NOT NULL,
  checksum_sha256    VARCHAR(64),
  size_bytes         BIGINT NOT NULL,
  mime_type          VARCHAR(255),
  original_filename  VARCHAR(500) NOT NULL,
  comment            VARCHAR(1000),
  processing_status  VARCHAR(30) NOT NULL DEFAULT 'PENDING',
  restored_from_id   UUID,
  created_by         UUID NOT NULL REFERENCES users(id),
  created_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE (tenant_id, id),
  UNIQUE (document_id, version_number),
  FOREIGN KEY (tenant_id, document_id) REFERENCES documents(tenant_id, id),
  FOREIGN KEY (tenant_id, storage_object_id) REFERENCES storage_objects(tenant_id, id),
  CONSTRAINT chk_version_processing CHECK (processing_status IN ('PENDING','SCANNING','PROCESSING','READY','FAILED','INFECTED'))
);

ALTER TABLE documents
  ADD CONSTRAINT fk_documents_current_version
  FOREIGN KEY (tenant_id, current_version_id) REFERENCES document_versions(tenant_id, id)
  DEFERRABLE INITIALLY DEFERRED;

CREATE TABLE document_renditions (
  id                 UUID PRIMARY KEY,
  tenant_id          UUID NOT NULL REFERENCES tenants(id),
  version_id         UUID NOT NULL,
  kind               VARCHAR(30) NOT NULL,
  storage_object_id  UUID NOT NULL,
  mime_type          VARCHAR(255) NOT NULL,
  created_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE (version_id, kind),
  FOREIGN KEY (tenant_id, version_id) REFERENCES document_versions(tenant_id, id),
  FOREIGN KEY (tenant_id, storage_object_id) REFERENCES storage_objects(tenant_id, id),
  CONSTRAINT chk_rendition_kind CHECK (kind IN ('THUMBNAIL','PREVIEW','TRANSCODED','OCR_TEXT'))
);

-- Extracted text (Tika/OCR). Kept relationally so search projections can always be rebuilt.
CREATE TABLE document_text (
  version_id   UUID PRIMARY KEY,
  tenant_id    UUID NOT NULL REFERENCES tenants(id),
  source       VARCHAR(20) NOT NULL,
  content      TEXT NOT NULL,
  language     VARCHAR(20),
  extracted_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  FOREIGN KEY (tenant_id, version_id) REFERENCES document_versions(tenant_id, id)
);

CREATE TABLE metadata_schemas (
  id          UUID PRIMARY KEY,
  tenant_id   UUID NOT NULL REFERENCES tenants(id),
  name        VARCHAR(200) NOT NULL,
  description VARCHAR(500),
  fields      JSONB NOT NULL DEFAULT '[]'::jsonb,
  created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE (tenant_id, id),
  UNIQUE (tenant_id, name)
);

CREATE TABLE document_metadata (
  document_id         UUID PRIMARY KEY,
  tenant_id           UUID NOT NULL REFERENCES tenants(id),
  metadata_schema_id  UUID,
  metadata_json       JSONB NOT NULL DEFAULT '{}'::jsonb,
  updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  FOREIGN KEY (tenant_id, document_id) REFERENCES documents(tenant_id, id),
  FOREIGN KEY (tenant_id, metadata_schema_id) REFERENCES metadata_schemas(tenant_id, id)
);
CREATE INDEX idx_document_metadata_gin ON document_metadata USING GIN (metadata_json jsonb_path_ops);

CREATE TABLE tags (
  id          UUID PRIMARY KEY,
  tenant_id   UUID NOT NULL REFERENCES tenants(id),
  name        VARCHAR(100) NOT NULL,
  created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE (tenant_id, id)
);
CREATE UNIQUE INDEX ux_tags_name ON tags (tenant_id, lower(name));

CREATE TABLE document_tag_mapping (
  tenant_id    UUID NOT NULL,
  document_id  UUID NOT NULL,
  tag_id       UUID NOT NULL,
  PRIMARY KEY (document_id, tag_id),
  FOREIGN KEY (tenant_id, document_id) REFERENCES documents(tenant_id, id) ON DELETE CASCADE,
  FOREIGN KEY (tenant_id, tag_id) REFERENCES tags(tenant_id, id) ON DELETE CASCADE
);
CREATE INDEX idx_tag_mapping_tag ON document_tag_mapping (tenant_id, tag_id);

-- ACL entries for folders and documents. principal_type: USER, ROLE, DEPARTMENT, TENANT.
CREATE TABLE acl_entries (
  id              UUID PRIMARY KEY,
  tenant_id       UUID NOT NULL REFERENCES tenants(id),
  resource_type   VARCHAR(20) NOT NULL,
  resource_id     UUID NOT NULL,
  principal_type  VARCHAR(20) NOT NULL,
  principal_id    UUID NOT NULL,
  permission      VARCHAR(20) NOT NULL,
  created_by      UUID REFERENCES users(id),
  created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE (tenant_id, resource_id, principal_type, principal_id),
  CONSTRAINT chk_acl_resource CHECK (resource_type IN ('FOLDER','DOCUMENT')),
  CONSTRAINT chk_acl_principal CHECK (principal_type IN ('USER','ROLE','DEPARTMENT','TENANT')),
  CONSTRAINT chk_acl_permission CHECK (permission IN ('READ','WRITE','MANAGE'))
);
CREATE INDEX idx_acl_principal ON acl_entries (tenant_id, principal_type, principal_id);

CREATE TABLE document_comments (
  id           UUID PRIMARY KEY,
  tenant_id    UUID NOT NULL REFERENCES tenants(id),
  document_id  UUID NOT NULL,
  author_id    UUID NOT NULL REFERENCES users(id),
  body         TEXT NOT NULL,
  page         INT,
  created_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  FOREIGN KEY (tenant_id, document_id) REFERENCES documents(tenant_id, id)
);
CREATE INDEX idx_comments_document ON document_comments (tenant_id, document_id, created_at);

-- Shares. External links store only a SHA-256 hash of the bearer token.
CREATE TABLE document_shares (
  id                  UUID PRIMARY KEY,
  tenant_id           UUID NOT NULL REFERENCES tenants(id),
  document_id         UUID NOT NULL,
  share_type          VARCHAR(20) NOT NULL,
  shared_with_user_id UUID REFERENCES users(id),
  token_hash          VARCHAR(64),
  permission          VARCHAR(20) NOT NULL DEFAULT 'READ',
  password_hash       VARCHAR(200),
  allow_download      BOOLEAN NOT NULL DEFAULT TRUE,
  max_downloads       INT,
  download_count      INT NOT NULL DEFAULT 0,
  expires_at          TIMESTAMPTZ,
  created_by          UUID NOT NULL REFERENCES users(id),
  created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  revoked_at          TIMESTAMPTZ,
  FOREIGN KEY (tenant_id, document_id) REFERENCES documents(tenant_id, id),
  CONSTRAINT chk_share_type CHECK (share_type IN ('USER','LINK')),
  CONSTRAINT chk_share_permission CHECK (permission IN ('READ','WRITE'))
);
CREATE UNIQUE INDEX ux_shares_token ON document_shares (token_hash) WHERE token_hash IS NOT NULL;
CREATE INDEX idx_shares_user ON document_shares (tenant_id, shared_with_user_id) WHERE revoked_at IS NULL;
CREATE INDEX idx_shares_document ON document_shares (tenant_id, document_id);

-- Upload sessions (multipart, direct-to-object-storage).
CREATE TABLE upload_sessions (
  id                  UUID PRIMARY KEY,
  tenant_id           UUID NOT NULL REFERENCES tenants(id),
  document_id         UUID NOT NULL,
  new_document        BOOLEAN NOT NULL,
  folder_id           UUID,
  file_name           VARCHAR(500) NOT NULL,
  mime_type           VARCHAR(255) NOT NULL,
  declared_size       BIGINT NOT NULL,
  declared_checksum   VARCHAR(64),
  part_size           BIGINT NOT NULL,
  part_count          INT NOT NULL,
  strategy            VARCHAR(20) NOT NULL,
  status              VARCHAR(20) NOT NULL,
  storage_provider    VARCHAR(50) NOT NULL,
  bucket              VARCHAR(255) NOT NULL,
  staging_key         VARCHAR(1024) NOT NULL,
  provider_upload_id  VARCHAR(1024),
  version_comment     VARCHAR(1000),
  checkin             BOOLEAN NOT NULL DEFAULT FALSE,
  metadata_json       JSONB,
  created_by          UUID NOT NULL REFERENCES users(id),
  created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  expires_at          TIMESTAMPTZ NOT NULL,
  completed_at        TIMESTAMPTZ,
  FOREIGN KEY (tenant_id, folder_id) REFERENCES folders(tenant_id, id),
  CONSTRAINT chk_upload_status CHECK (status IN ('INITIATED','UPLOADING','COMPLETED','ABORTED','EXPIRED','FAILED')),
  CONSTRAINT chk_upload_strategy CHECK (strategy IN ('SINGLE','MULTIPART'))
);
CREATE INDEX idx_upload_sessions_expiry ON upload_sessions (status, expires_at);
CREATE INDEX idx_upload_sessions_user ON upload_sessions (tenant_id, created_by, created_at DESC);

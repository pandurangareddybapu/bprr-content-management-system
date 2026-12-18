# Architecture: blueprint → implementation

This document maps each section of the *Enterprise DMS + ECM Open-Source Technical Architecture Blueprint* to
the code in this repository, and records where the implementation deliberately differs.

## 1. Shape of the system

The blueprint recommends "a small number of deployable services and clear module boundaries", extracting
services only when scaling or ownership justifies it. The backend is therefore a **modular monolith** whose
packages mirror the blueprint's initial service boundaries (§4.1), deployed as two roles from one image:
**API pods** (`EVENTS_CONSUME=false`) and **worker pools** (`EVENTS_CONSUMERS=<consumer list>`), each scaled
independently (Helm `workerPools`).

| Blueprint service (§4.1) | Package (`backend/src/main/java/com/bprr/ecm/…`) |
|---|---|
| identity-integration-service | `common/security` (OIDC resource server, JIT provisioning, local tokens), `platform/api/AuthController` |
| tenant-service | `platform` (tenants, users, memberships, departments, roles) |
| content-core-service | `content` (folders, documents, versions, metadata, tags, comments, lifecycle) |
| access-control-service | `access` (ACL model, `AccessService`, OPA client) |
| storage-service | `storage` (port + S3/local adapters), `upload` (upload sessions) |
| search-service | `search` (projection builder, PostgreSQL & OpenSearch engines, reconciliation) |
| workflow-service | `workflow` |
| content-processing-service | `processing` (orchestrator, job store, workers) |
| audit-service | `audit` |
| notification-service | `notification` |
| (governance) | `retention` (policies, legal holds, disposition), `sharing`, `admin` |

Each module has `api` (controllers/DTOs), `application` (use cases), `domain` (entities, rules) and
`infrastructure` (repositories, adapters) layers (hexagonal style, §6). Modules publish facts through the
outbox instead of writing each other's tables; read-side joins are confined to query services.

## 2. Data (§7)

* Flyway migrations `V1`–`V4`: platform core, content core, processing/search/workflow/governance, row-level security.
* Every tenant-owned table carries `tenant_id`; relationships use **composite `(tenant_id, id)` foreign keys**, so
  rows can never reference another tenant's rows.
* **RLS as defense in depth**: `TenantAwareTransactionManager` sets `app.tenant_id` with `set_config(…, true)`
  (transaction-local, safe with pools and PgBouncer transaction mode) at the start of every transaction; policies are
  `FORCE`d so they apply to the table owner. Statements without context see nothing (verified by an integration test).
  Platform jobs use an explicit, audited system context.
* `audit_events` is **range-partitioned by month** (partitions created ahead by a scheduled job) and **append-only**
  (update trigger raises).
* JSONB for custom metadata with a GIN index; B-tree indexes for listings; keyset pagination everywhere.
* Identifiers are UUIDv7 (time-ordered) for index locality.

## 3. Object storage (§8)

* `StoragePort` with `S3StorageAdapter` (AWS SDK v2, path-style, presigned part/GET URLs, server-side multipart copy
  above 5 GB; works with Ceph RGW) and `LocalStorageAdapter` (filesystem emulation of buckets, multipart and
  HMAC-signed URLs with Range support for development).
* Logical buckets `company-{originals,previews,thumbnails,transcoded,ocr,archive,quarantine,staging}`; keys
  `{tenant}/{category}/{yyyy}/{mm}/{document}/{version}/{kind}` — opaque, version-specific, never overwritten.
* **Upload lifecycle (§8.1)**: `POST /uploads` authorizes (tenant, folder ACL, quota, size, blocked types) →
  presigned part URLs → client PUTs parts directly → `complete` verifies size, registers the object as
  `QUARANTINED`, creates the version and writes `content.upload.completed` to the outbox → security worker verifies
  SHA-256 (against the client's declared checksum), magic bytes and ClamAV, then promotes to `originals`
  (or moves to `quarantine`). Abandoned sessions are aborted by a scheduled job.
* **Download lifecycle (§8.2)**: full authorization → short-lived signed URL (`ecm.storage.download-url-ttl`,
  default 5 min) → direct download with HTTP Range → audit event.

## 4. Search (§9)

* `search_documents` is the rebuildable projection and reconciliation ledger; with `SEARCH_ENGINE=opensearch` the
  same projection is pushed to the index `dms-documents-v1` behind alias `dms-documents` (explicit mapping, routing
  by tenant).
* **Security trimming**: the engine query is pre-filtered by tenant and by owner / ACL-path / user-share terms; every
  hit is then re-verified against PostgreSQL with the same predicate used for listings before it is returned.
* Keyset (`search_after`) pagination, facets, highlighted snippets (HTML-escaped).
* Nightly reconciliation re-projects documents changed after their last indexing; `POST /admin/search/reindex` rebuilds a tenant.

## 5. Events and processing (§10)

* **Transactional outbox** (`outbox_events`) written in the same transaction as the state change; `OutboxRelay`
  publishes with `FOR UPDATE SKIP LOCKED` (multi-instance safe) to Kafka or the in-process bus.
* Topics follow the blueprint (`content.upload.completed`, `content.security.scan.requested/completed`, …). Events
  carry ids, tenant, schema version and object references — never binaries.
* Consumers are idempotent (`processed_events` per consumer); each handler is its own Kafka consumer group with
  exponential backoff and `<topic>.DLT` dead-letter topics.
* Job state, attempts and errors are tracked in `processing_jobs`; failed jobs are retried with exponential backoff
  through the delayed outbox and end in `DEAD` + `content.processing.failed`; stuck `RUNNING` jobs are recovered;
  operators can replay jobs or reprocess documents (e.g. after an OCR upgrade).
* Workers: security scan (Tika detection + ClamAV INSTREAM), extraction (Tika, bounded output), OCR (Tesseract,
  PDF rasterization with PDFBox), media (thumbnails via ImageIO/PDFBox/FFmpeg, H.264/AAC or MP3 transcodes,
  LibreOffice PDF previews when installed), indexing. External tools run out-of-process with time limits.

## 6. API (§11)

Versioned under `/api/v1`, OpenAPI 3 at `/v3/api-docs` (the TypeScript client is generated from it). Standards
implemented: consistent `ApiError` with `correlationId`; cursor pagination with stable sorts; `Idempotency-Key`
for POSTs (stored per tenant/user, replayed, 422 on payload mismatch); `ETag`/`If-Match` on document metadata;
no storage credentials or internal paths in responses (URLs are short-lived and narrowly scoped). See [api.md](api.md).

Deviations: document creation happens through `POST /uploads` (the blueprint's example response already returns the
`documentId` from the upload); version restore is `POST /documents/{id}/restore {versionId}` and trash restore is
`POST /documents/{id}/undelete`; `POST /workflows/{id}/approve` takes a workflow *instance* id (task-level endpoints
`/workflow-tasks/{id}/approve|reject` are also provided).

## 7. Security (§12)

See [security.md](security.md). Authorization decision order (§12.1) is implemented in `PrincipalResolver`
(token → user → tenant membership → role permissions) and `AccessService` (ACL/ownership/shares/department
inheritance → lifecycle, legal hold, retention guards in `DocumentService` → optional OPA). Denials are audited.

## 8. Frontend (§5)

npm-workspaces + Turborepo monorepo. Web: React 19, Vite, MUI, TanStack Query (server state), Zustand (session,
uploads), React Hook Form + Zod, React Router, virtualized lists (`@tanstack/react-virtual`), Playwright e2e.
All journeys from §5.1 are implemented: dashboard, my documents, shared with me, department library, folder explorer,
document details & preview, version history, media library, advanced search, upload manager, approval inbox, audit
and administration. The admin console is part of the web portal (`/admin/*`, permission-gated) rather than a
separate app; the routes are isolated so it can be split out if required. Mobile: Expo/React Native sharing the API
client and upload engine, with a persisted offline upload queue.

## 9. Hybrid deployment & DR (§13–14)

Helm chart, Argo CD application and OpenTofu stack per site; independent clusters per site with asynchronous
replication of the data layer (Ceph multisite, PostgreSQL streaming/PITR). The runbook is in
[operations.md](operations.md).

## 10. Not included / to validate

* Capacity, throughput and DR objectives (§13, §15) are targets that must be proven with the benchmark plan in
  [operations.md](operations.md); nothing here claims they are met at 1 PB scale.
* Semantic/vector search (§9) is intentionally not a launch dependency.
* Whisper transcription is an optional worker type (`TRANSCRIBE` job) not enabled by default.

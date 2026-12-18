# BPRR Enterprise Content Platform

A multi-tenant **Document Management (DMS) + Enterprise Content Management (ECM)** platform built from the
*Enterprise DMS + ECM Open-Source Technical Architecture Blueprint*: React/TypeScript web portal and admin
console, React Native mobile app, Java 21 / Spring Boot domain services, PostgreSQL (source of truth, row-level
security), S3-compatible object storage (Ceph RGW), OpenSearch, Apache Kafka, Keycloak, OPA, ClamAV, Apache Tika,
Tesseract and FFmpeg.

```
backend/            Spring Boot modular monolith (one package per domain, extractable into services)
frontend/
  apps/web-portal/  React + Vite + MUI web portal incl. administration console
  apps/mobile-app/  React Native (Expo) app for Android and iOS
  packages/api-client/  OpenAPI-generated TypeScript client (shared by web and mobile)
  packages/shared/      Resumable upload engine, formatting, permission helpers
deploy/
  compose/          Full local stack (Postgres, Kafka, OpenSearch, SeaweedFS S3, ClamAV, Keycloak, OPA, APISIX, Jaeger…)
  helm/ecm-platform Kubernetes chart (API, independent worker pools, web, HPA, PDB, NetworkPolicies)
  opentofu/         Per-site provisioning of the application layer
  keycloak/ apisix/ opa/ prometheus/ grafana/ postgres/ seaweedfs/
docs/               Architecture mapping, API, security, operations & DR, license register
```

## What it does

| Area | Capabilities |
|---|---|
| Documents | Folder hierarchy, metadata schemas (typed JSONB), tags, immutable versions, version restore, check-out/check-in, lifecycle states, trash + purge, comments |
| Content | Images, audio, video; thumbnails, PDF previews of office files, browser-friendly transcodes, Range streaming, OCR, text extraction |
| Upload/download | Direct client ↔ object storage transfer with short-lived signed URLs; multipart, parallel, resumable uploads; server-side size, checksum and magic-byte verification; quarantine before publication |
| Discovery | Full-text + metadata search with facets, snippets, keyset (`search_after`) pagination; security trimming in the engine *and* re-verified in PostgreSQL; PostgreSQL FTS or OpenSearch |
| Collaboration | User shares, password-protected expiring public links with download limits, multi-step approval workflows (user/role/department assignees), in-app + e-mail notifications |
| Governance | RBAC + inherited folder/document ACLs + optional OPA (ABAC), retention policies with disposition (delete/archive/review), legal holds, append-only partitioned audit trail with hash-chained export |
| Platform | Multi-tenancy (tenant context on every request, composite tenant FKs, PostgreSQL RLS), Keycloak OIDC or local login, idempotency keys, ETags, cursor pagination, correlation IDs, transactional outbox → Kafka, retries/dead-letter, metrics & tracing |

## Quick start (development, no containers)

Requirements: Java 21, Maven 3.9, Node 22, PostgreSQL 16.

```bash
# 1. Database (non-superuser owner so row-level security applies)
createuser ecm --pwprompt        # password: ecm
createdb ecm --owner ecm

# 2. Backend on :8080 (local storage adapter, in-process events, PostgreSQL search, demo data)
cd backend && mvn spring-boot:run

# 3. Web portal on :5173 (proxies /api and /storage to :8080)
cd frontend && npm ci && npm run dev
```

Sign in at http://localhost:5173 with a demo account:

| User | Password | Role |
|---|---|---|
| admin | admin123 | Platform + tenant administrator (Acme, Globex) |
| alice | Passw0rd! | Finance, contributor, workflow manager |
| bob | Passw0rd! | Legal, records manager (retention, legal holds, audit, read-all) |
| carol | Passw0rd! | Engineering, contributor |
| dave | Passw0rd! | Human Resources, reader |
| erin | Passw0rd! | Administrator of the separate Globex tenant |

API docs: http://localhost:8080/swagger-ui.html

## Full stack with Docker Compose

```bash
cp .env.example .env    # adjust secrets
docker compose -f deploy/compose/docker-compose.yml up -d --build
```

Portal through APISIX at http://localhost:9080, Keycloak at http://localhost:8180 (set `AUTH_MODE=oidc` to use it;
realm `ecm` contains the same demo users), Jaeger at http://localhost:16686. Add `--profile observability` for
Prometheus and Grafana.

## Mobile app

```bash
cd frontend/apps/mobile-app && npm ci
EXPO_PUBLIC_API_BASE_URL=http://<your-ip>:8080 npx expo start
```

## Tests

```bash
cd backend && mvn verify                       # unit + integration tests (Testcontainers PostgreSQL)
# or against an existing empty database owned by a non-superuser:
ECM_TEST_DB_URL=jdbc:postgresql://localhost:5432/ecm_it mvn verify

cd frontend && npm run typecheck && npm test --workspace @ecm/shared
cd frontend/apps/web-portal && npx playwright test   # e2e against a running stack
docker run --rm -v $PWD/deploy/opa:/p openpolicyagent/opa:1.4.2 test /p
```

## Configuration

All settings live under `ecm.*` in `backend/src/main/resources/application.yml` and can be set by environment
variable. The most important switches:

| Variable | Values | Purpose |
|---|---|---|
| `AUTH_MODE` | `local` \| `oidc` | Built-in login (dev) or Keycloak resource server |
| `STORAGE_PROVIDER` | `local` \| `s3` | Filesystem emulation with signed URLs, or S3 API (Ceph RGW) |
| `EVENTS_PUBLISHER` | `local` \| `kafka` | In-process bus or Kafka (consumer groups per worker, DLT) |
| `EVENTS_CONSUME` / `EVENTS_CONSUMERS` | bool / list | Run API-only pods or dedicated worker pools |
| `SEARCH_ENGINE` | `postgres` \| `opensearch` | Search projection engine |
| `CLAMAV_ENABLED`, `OPA_URL` | | Malware scanning, external policy decisions |

See [docs/architecture.md](docs/architecture.md) for how each blueprint decision is implemented,
[docs/security.md](docs/security.md), [docs/operations.md](docs/operations.md) and
[docs/license-register.md](docs/license-register.md).

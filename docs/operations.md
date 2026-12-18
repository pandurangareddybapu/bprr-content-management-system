# Operations, scaling and disaster recovery

## Topology

| Component | Kubernetes object / location | Scaling |
|---|---|---|
| API | `ecm-api` Deployment (HPA 3–20, PDB minAvailable 2, zone spread) | CPU-based autoscaling |
| Workers | `ecm-worker-<pool>` Deployments (`general`, `ocr`, `media`) | Per pool; scale on Kafka consumer lag (KEDA recommended) |
| Web | `ecm-web` (static NGINX) | Static assets cacheable at a CDN |
| PostgreSQL | Primary + standby, PgBouncer (transaction pooling is safe: tenant context is transaction-local) | Read replicas, partitioning, query tuning |
| Ceph RGW | Rook-managed, dedicated storage nodes | Add OSD nodes / gateways |
| OpenSearch, Kafka, Valkey, Keycloak | Operated as platform services | See blueprint §14.2 |

## Scheduled jobs (cluster-safe via `scheduler_locks` leases)

| Job | Default | Purpose |
|---|---|---|
| Outbox relay | every 500 ms | Publishes committed events |
| Abandoned uploads | every 5 min | Aborts expired multipart sessions and deletes staged parts |
| Stuck job recovery | every 2 min | Re-queues jobs whose worker died |
| Retention disposition | 02:15 daily | Delete / archive / review expired records, purge old trash |
| Search reconciliation | 03:30 daily | Re-projects documents changed after their last indexing |
| Audit partitions | 01:00 daily | Creates the next three monthly partitions |
| Outbox cleanup | hourly | Removes published events older than 7 days |

## Observability

* Metrics: `/actuator/prometheus` (HTTP latency histograms, HikariCP, JVM, `ecm_events_handled_total{consumer,outcome}`,
  `ecm_processing_duration_seconds{job,outcome}`, `ecm_processing_failures_total{job,dead}`). No document or user ids are used as labels.
* Alerts: `deploy/prometheus/alerts.yml` (error rate, p95 latency, dead jobs, consumer errors, DB pool).
* Traces: OpenTelemetry via Micrometer Tracing → OTLP (Jaeger). Logs carry `traceId`, `correlationId`, `tenantId`.
* Admin console: `/admin` (usage, governance, processing backlog), `/admin/processing` (retry/replay), `/admin/audit`.

## Disaster recovery runbook (blueprint §13.1)

Targets (to be proven by exercises): critical metadata RPO ≤ 5 min, object RPO ≤ 15 min, critical application
RTO 60 min, full platform RTO 4 h.

1. **Declare the incident**; record the failover authority. Check replication lag: PostgreSQL
   (`pg_stat_replication` / last WAL received on the DR standby) and Ceph multisite (`radosgw-admin sync status`).
2. **Identity, secrets, certificates, network**: restore Keycloak (DB + realm config), unseal OpenBao, issue/restore
   certificates (cert-manager), switch DNS/GSLB only after step 8.
3. **PostgreSQL**: promote the DR standby (or PITR restore). Validate: `SELECT max(created_at) FROM outbox_events`,
   migration version (`flyway_schema_history`), row counts per tenant.
4. **Object storage**: promote the secondary Ceph zone to master. Verify a sample of recent objects:
   `SELECT bucket, object_key, checksum_sha256 FROM storage_objects ORDER BY created_at DESC LIMIT 100` and compare hashes.
5. **Kafka**: start the DR cluster empty or from MirrorMaker 2 replicas. Events are recoverable from the database:
   unpublished outbox rows are relayed automatically; re-run processing with `POST /admin/documents/{id}/reprocess`
   or by resetting failed jobs.
6. **Start services** with workers scaled down (`workerPools[*].replicas=0`), then the API; scale workers gradually.
7. **Search**: restore an OpenSearch snapshot or rebuild from PostgreSQL (`POST /admin/search/reindex` per tenant);
   PostgreSQL remains authoritative meanwhile.
8. **Smoke tests**: login, folder listing, authorization denial for a foreign tenant, upload (multipart), download
   with Range, search, audit query. `frontend/apps/web-portal/e2e` contains automated checks.
9. **Reconcile**: compare `storage_objects` with bucket listings (missing objects → mark versions FAILED and notify
   owners); run search reconciliation; then reopen traffic. **Failback** follows the same order in reverse after
   re-establishing replication.

## Performance validation plan (§15)

| Operation | Target p95 | How to measure |
|---|---|---|
| Metadata retrieval | < 200 ms | k6 `GET /documents/{id}` with realistic ACL depth |
| Folder listing | < 300 ms | k6 `GET /folders/{id}/children` (1k–100k children, cursor paging) |
| Metadata search | < 500 ms | OpenSearch Benchmark + k6 `POST /search/documents` |
| Full-text search | < 1 s | k6 `POST /search/content` with permission filters |
| Upload initiation | < 300 ms | k6 `POST /uploads` |
| Permission evaluation | < 100 ms | Micrometer timers on `AccessService` |
| Download authorization | < 300 ms | k6 `GET /documents/{id}/download` |

Measure transfer throughput separately (MB/s) against Ceph RGW with an S3 benchmark tool, using a realistic mix
of small documents, large PDFs, images and media.

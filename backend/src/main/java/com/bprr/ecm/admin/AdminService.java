package com.bprr.ecm.admin;

import com.bprr.ecm.access.application.AccessService;
import com.bprr.ecm.access.domain.Permission;
import com.bprr.ecm.common.api.ApiException;
import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.common.db.SchedulerLock;
import com.bprr.ecm.common.security.CurrentUser;
import com.bprr.ecm.common.security.Security;
import com.bprr.ecm.common.tenant.TenantContext;
import com.bprr.ecm.content.application.DocumentService;
import com.bprr.ecm.events.OutboxService;
import com.bprr.ecm.events.Topics;
import com.bprr.ecm.processing.application.JobStore;
import com.bprr.ecm.search.application.SearchIndexer;
import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Administration, operations dashboards and platform maintenance jobs. */
@Service
public class AdminService {
  private static final Logger log = LoggerFactory.getLogger(AdminService.class);

  private static final Map<String, String> REQUEST_TOPICS = Map.of(
      "SECURITY_SCAN", Topics.SCAN_REQUESTED, "EXTRACT", Topics.EXTRACT_REQUESTED, "OCR", Topics.OCR_REQUESTED,
      "THUMBNAIL", Topics.MEDIA_REQUESTED, "PREVIEW", Topics.MEDIA_REQUESTED, "TRANSCODE", Topics.MEDIA_REQUESTED,
      "INDEX", Topics.INDEX_REQUESTED);

  private final JdbcTemplate jdbc;
  private final JobStore jobs;
  private final OutboxService outbox;
  private final SearchIndexer indexer;
  private final DocumentService documents;
  private final AccessService access;
  private final TransactionTemplate tx;
  private final SchedulerLock lock;
  private final EcmProperties props;

  public AdminService(JdbcTemplate jdbc, JobStore jobs, OutboxService outbox, SearchIndexer indexer,
                      DocumentService documents, AccessService access, TransactionTemplate tx, SchedulerLock lock,
                      EcmProperties props) {
    this.jdbc = jdbc;
    this.jobs = jobs;
    this.outbox = outbox;
    this.indexer = indexer;
    this.documents = documents;
    this.access = access;
    this.tx = tx;
    this.lock = lock;
    this.props = props;
  }

  // ------------------------------------------------------------------ user dashboard

  @Transactional(readOnly = true)
  public Map<String, Object> dashboard() {
    CurrentUser u = Security.current();
    UUID t = u.requireTenant();
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("myDocuments", jdbc.queryForObject("SELECT count(*) FROM documents WHERE tenant_id = ? AND owner_id = ? "
        + "AND deleted_at IS NULL AND purged_at IS NULL", Long.class, t, u.userId()));
    out.put("myStorageBytes", jdbc.queryForObject("SELECT coalesce(sum(size_bytes), 0) FROM documents WHERE tenant_id = ? "
        + "AND owner_id = ? AND purged_at IS NULL", Long.class, t, u.userId()));
    out.put("sharedWithMe", jdbc.queryForObject("SELECT count(DISTINCT document_id) FROM document_shares WHERE tenant_id = ? "
        + "AND shared_with_user_id = ? AND revoked_at IS NULL AND (expires_at IS NULL OR expires_at > NOW())", Long.class, t, u.userId()));
    out.put("unreadNotifications", jdbc.queryForObject("SELECT count(*) FROM notifications WHERE tenant_id = ? AND user_id = ? "
        + "AND read_at IS NULL", Long.class, t, u.userId()));
    AccessService.Principals p = access.principals(u);
    out.put("pendingApprovals", jdbc.queryForObject("SELECT count(*) FROM workflow_tasks WHERE tenant_id = ? AND status = 'PENDING' "
            + "AND ((assignee_type = 'USER' AND assignee_id = ?) OR (assignee_type = 'ROLE' AND assignee_id = ANY(?)) "
            + "OR (assignee_type = 'DEPARTMENT' AND assignee_id = ANY(?)))", Long.class, t, u.userId(),
        array(p.roleIds()), array(p.departmentIds())));
    out.put("myActivity", jdbc.queryForList("SELECT a.occurred_at, a.action, a.document_id, d.name AS document_name "
        + "FROM audit_events a LEFT JOIN documents d ON d.id = a.document_id WHERE a.tenant_id = ? AND a.actor_id = ? "
        + "AND a.occurred_at > NOW() - INTERVAL '30 days' ORDER BY a.occurred_at DESC LIMIT 10", t, u.userId()));
    out.put("tenantUsage", jdbc.queryForMap("SELECT t.name, t.storage_quota_bytes AS quota, "
        + "(SELECT coalesce(sum(file_size), 0) FROM storage_objects WHERE tenant_id = t.id AND state <> 'DELETED') AS used "
        + "FROM tenants t WHERE t.id = ?", t));
    return out;
  }

  // ------------------------------------------------------------------ admin statistics

  @Transactional(readOnly = true)
  public Map<String, Object> stats() {
    CurrentUser u = Security.current();
    if (!u.isTenantAdmin() && !u.hasPermission("AUDIT_READ") && !u.hasPermission("PROCESSING_MANAGE")) {
      throw ApiException.forbidden("Administrative statistics require admin, audit or processing permissions");
    }
    UUID t = u.requireTenant();
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("documents", jdbc.queryForMap("SELECT count(*) FILTER (WHERE deleted_at IS NULL AND purged_at IS NULL) AS live, "
        + "count(*) FILTER (WHERE deleted_at IS NOT NULL AND purged_at IS NULL) AS trashed, "
        + "count(*) FILTER (WHERE purged_at IS NOT NULL) AS purged, "
        + "count(*) FILTER (WHERE legal_hold_count > 0) AS on_hold, "
        + "count(*) FILTER (WHERE retain_until > NOW()) AS retained, "
        + "coalesce(sum(size_bytes) FILTER (WHERE purged_at IS NULL), 0) AS bytes FROM documents WHERE tenant_id = ?", t));
    out.put("storageByArea", jdbc.queryForList("SELECT bucket, state, count(*) AS objects, coalesce(sum(file_size), 0) AS bytes "
        + "FROM storage_objects WHERE tenant_id = ? GROUP BY bucket, state ORDER BY bytes DESC", t));
    out.put("byCategory", jdbc.queryForList("SELECT content_category AS category, count(*) AS documents, "
        + "coalesce(sum(size_bytes), 0) AS bytes FROM documents WHERE tenant_id = ? AND purged_at IS NULL AND deleted_at IS NULL "
        + "GROUP BY 1 ORDER BY 2 DESC", t));
    out.put("byDepartment", jdbc.queryForList("SELECT coalesce(dp.name, 'Unassigned') AS department, count(*) AS documents, "
        + "coalesce(sum(d.size_bytes), 0) AS bytes FROM documents d LEFT JOIN departments dp ON dp.id = d.department_id "
        + "WHERE d.tenant_id = ? AND d.purged_at IS NULL AND d.deleted_at IS NULL GROUP BY 1 ORDER BY 3 DESC", t));
    out.put("byStatus", jdbc.queryForList("SELECT status, count(*) AS documents FROM documents WHERE tenant_id = ? "
        + "AND purged_at IS NULL AND deleted_at IS NULL GROUP BY 1 ORDER BY 2 DESC", t));
    out.put("processing", jdbc.queryForList("SELECT job_type, status, count(*) AS jobs FROM processing_jobs WHERE tenant_id = ? "
        + "GROUP BY 1, 2 ORDER BY 1, 2", t));
    out.put("approvalBacklog", jdbc.queryForObject("SELECT count(*) FROM workflow_tasks WHERE tenant_id = ? AND status = 'PENDING'",
        Long.class, t));
    out.put("uploadsPerDay", jdbc.queryForList("SELECT date_trunc('day', created_at)::date AS day, count(*) AS versions, "
        + "coalesce(sum(size_bytes), 0) AS bytes FROM document_versions WHERE tenant_id = ? AND created_at > NOW() - INTERVAL '30 days' "
        + "GROUP BY 1 ORDER BY 1", t));
    out.put("activeUsers30d", jdbc.queryForObject("SELECT count(DISTINCT actor_id) FROM audit_events WHERE tenant_id = ? "
        + "AND occurred_at > NOW() - INTERVAL '30 days'", Long.class, t));
    out.put("deniedAccess7d", jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE tenant_id = ? AND outcome = 'DENIED' "
        + "AND occurred_at > NOW() - INTERVAL '7 days'", Long.class, t));
    out.put("outboxBacklog", TenantContext.callAsSystem(() -> jdbc.queryForObject(
        "SELECT count(*) FROM outbox_events WHERE published_at IS NULL AND tenant_id = ?", Long.class, t)));
    return out;
  }

  // ------------------------------------------------------------------ processing operations

  @Transactional(readOnly = true)
  public List<Map<String, Object>> jobs(String status, String jobType, UUID documentId) {
    CurrentUser u = Security.current();
    if (documentId != null) {
      access.requireDocument(u, documents.load(documentId, true), Permission.READ, "PROCESSING_READ");
    } else {
      u.requirePermission("PROCESSING_MANAGE");
    }
    return jdbc.queryForList("SELECT j.id, j.document_id, d.name AS document_name, j.version_id, j.job_type, j.status, "
            + "j.attempts, j.max_attempts, j.last_error, j.result::text AS result, j.created_at, j.started_at, j.finished_at, j.updated_at "
            + "FROM processing_jobs j JOIN documents d ON d.id = j.document_id WHERE j.tenant_id = ? "
            + "AND (?::text IS NULL OR j.status = ?) AND (?::text IS NULL OR j.job_type = ?) AND (?::uuid IS NULL OR j.document_id = ?) "
            + "ORDER BY j.updated_at DESC LIMIT 500",
        u.requireTenant(), status, status, jobType, jobType, documentId, documentId);
  }

  /** Operator replay of a failed/dead job (e.g. after a parser upgrade). */
  @Transactional
  public void retry(UUID jobId) {
    CurrentUser u = Security.current();
    u.requirePermission("PROCESSING_MANAGE");
    JobStore.Job job = jobs.get(jobId);
    if (job == null || !job.tenantId().equals(u.requireTenant())) {
      throw ApiException.notFound("Job");
    }
    if ("RUNNING".equals(job.status())) {
      throw ApiException.conflict("JOB_RUNNING", "Job is running");
    }
    jobs.resetForRetry(jobId);
    Map<String, Object> data = new LinkedHashMap<>();
    if (List.of("THUMBNAIL", "PREVIEW", "TRANSCODE").contains(job.jobType())) {
      data.put("jobType", job.jobType());
    }
    outbox.publish(REQUEST_TOPICS.get(job.jobType()), job.tenantId(), job.documentId(), job.versionId(), data);
  }

  /** Reprocesses a document's current version from extraction onwards (e.g. new OCR languages). */
  @Transactional
  public void reprocess(UUID documentId) {
    CurrentUser u = Security.current();
    u.requirePermission("PROCESSING_MANAGE");
    var d = documents.load(documentId, false);
    if (d.getCurrentVersionId() == null) {
      throw ApiException.conflict("NOT_READY", "Document has no published version");
    }
    jdbc.update("UPDATE document_versions SET processing_status = 'PROCESSING' WHERE id = ?", d.getCurrentVersionId());
    jdbc.update("DELETE FROM processing_jobs WHERE version_id = ? AND job_type <> 'SECURITY_SCAN'", d.getCurrentVersionId());
    outbox.publish(Topics.SCAN_COMPLETED, d.getTenantId(), documentId, d.getCurrentVersionId(),
        Map.of("clean", true, "reprocess", true));
  }

  public int reindexTenant() {
    CurrentUser u = Security.current();
    u.requirePermission("PROCESSING_MANAGE");
    return indexer.rebuildTenant(u.requireTenant());
  }

  // ------------------------------------------------------------------ maintenance

  /** Re-queues jobs left RUNNING by a crashed worker. */
  @Scheduled(fixedDelayString = "PT2M", initialDelayString = "PT30S")
  public void recoverStuckJobs() {
    lock.runExclusive("stuck-job-recovery", Duration.ofMinutes(2), () -> {
      long staleSeconds = props.getProcessing().getToolTimeout().toSeconds() + 300;
      List<Map<String, Object>> stuck = TenantContext.callAsSystem(() -> tx.execute(s -> jdbc.queryForList(
          "UPDATE processing_jobs SET status = 'FAILED', last_error = 'Worker lost (timeout)', updated_at = NOW() "
              + "WHERE status = 'RUNNING' AND started_at < NOW() - make_interval(secs => ?) "
              + "RETURNING id, tenant_id, document_id, version_id, job_type, attempts, max_attempts", (double) staleSeconds)));
      for (Map<String, Object> j : stuck) {
        UUID tenantId = (UUID) j.get("tenant_id");
        String type = (String) j.get("job_type");
        boolean dead = ((Integer) j.get("attempts")) >= ((Integer) j.get("max_attempts"));
        TenantContext.runAs(tenantId, () -> tx.executeWithoutResult(s -> {
          if (dead) {
            jdbc.update("UPDATE processing_jobs SET status = 'DEAD' WHERE id = ?", j.get("id"));
            outbox.publish(Topics.PROCESSING_FAILED, tenantId, (UUID) j.get("document_id"), (UUID) j.get("version_id"),
                Map.of("jobId", j.get("id").toString(), "jobType", type, "error", "Worker lost"));
          } else {
            Map<String, Object> data = List.of("THUMBNAIL", "PREVIEW", "TRANSCODE").contains(type)
                ? Map.of("jobType", type) : Map.of();
            outbox.publish(REQUEST_TOPICS.get(type), tenantId, (UUID) j.get("document_id"), (UUID) j.get("version_id"), data);
          }
        }));
      }
      if (!stuck.isEmpty()) {
        log.warn("Recovered {} stuck processing jobs", stuck.size());
      }
    });
  }

  /** Keeps monthly audit partitions provisioned ahead of time. */
  @Scheduled(cron = "0 0 1 * * *")
  public void ensureAuditPartitions() {
    lock.runExclusive("audit-partitions", Duration.ofMinutes(10), () ->
        TenantContext.runAsSystem(() -> tx.executeWithoutResult(s -> {
          LocalDate month = LocalDate.now().withDayOfMonth(1);
          for (int i = 0; i < 3; i++) {
            jdbc.queryForList("SELECT ensure_audit_partition(?::date)", month.plusMonths(i).toString());
          }
        })));
  }

  private java.sql.Array array(UUID[] ids) {
    return jdbc.execute((java.sql.Connection c) -> c.createArrayOf("uuid", ids));
  }
}

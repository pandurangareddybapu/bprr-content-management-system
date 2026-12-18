package com.bprr.ecm.retention.application;

import com.bprr.ecm.access.application.AccessService;
import com.bprr.ecm.access.domain.Permission;
import com.bprr.ecm.audit.application.AuditService;
import com.bprr.ecm.common.api.ApiException;
import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.common.security.CurrentUser;
import com.bprr.ecm.common.security.Security;
import com.bprr.ecm.common.tenant.TenantContext;
import com.bprr.ecm.common.util.Ids;
import com.bprr.ecm.content.application.DocumentService;
import com.bprr.ecm.content.domain.Document;
import com.bprr.ecm.content.domain.DocumentStatus;
import com.bprr.ecm.content.infrastructure.DocumentRepository;
import com.bprr.ecm.events.OutboxService;
import com.bprr.ecm.events.Topics;
import com.bprr.ecm.notification.application.NotificationService;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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

/** Records management: retention policies, legal holds and controlled disposition. */
@Service
public class RetentionService {
  private static final Logger log = LoggerFactory.getLogger(RetentionService.class);

  public record PolicyView(UUID id, String name, String description, int retentionDays, String triggerEvent,
                           String disposition, long documentCount, Instant createdAt) {}
  public record HoldView(UUID id, String name, String reason, String matterRef, String status, UUID createdBy,
                         String createdByName, Instant createdAt, Instant releasedAt, long documentCount) {}
  public record HoldDocument(UUID documentId, String name, String status, Instant addedAt) {}
  public record RunResult(int deleted, int archived, int reviewNotified, int trashPurged) {}

  private final JdbcTemplate jdbc;
  private final DocumentService documents;
  private final DocumentRepository documentRepo;
  private final AccessService access;
  private final AuditService audit;
  private final NotificationService notifications;
  private final OutboxService outbox;
  private final EcmProperties props;
  private final TransactionTemplate tx;
  private final com.bprr.ecm.common.db.SchedulerLock lock;

  public RetentionService(JdbcTemplate jdbc, DocumentService documents, DocumentRepository documentRepo,
                          AccessService access, AuditService audit, NotificationService notifications,
                          OutboxService outbox, EcmProperties props, TransactionTemplate tx,
                          com.bprr.ecm.common.db.SchedulerLock lock) {
    this.lock = lock;
    this.jdbc = jdbc;
    this.documents = documents;
    this.documentRepo = documentRepo;
    this.access = access;
    this.audit = audit;
    this.notifications = notifications;
    this.outbox = outbox;
    this.props = props;
    this.tx = tx;
  }

  // ------------------------------------------------------------------ policies

  @Transactional(readOnly = true)
  public List<PolicyView> policies() {
    return jdbc.query("SELECT p.*, (SELECT count(*) FROM documents d WHERE d.retention_policy_id = p.id AND d.purged_at IS NULL) AS n "
            + "FROM retention_policies p WHERE p.tenant_id = ? ORDER BY p.name",
        (rs, i) -> new PolicyView(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("description"),
            rs.getInt("retention_days"), rs.getString("trigger_event"), rs.getString("disposition"), rs.getLong("n"),
            rs.getTimestamp("created_at").toInstant()), Security.current().requireTenant());
  }

  @Transactional
  public PolicyView savePolicy(UUID id, String name, String description, int days, String trigger, String disposition) {
    CurrentUser u = Security.current();
    u.requirePermission("RETENTION_MANAGE");
    if (days <= 0 || days > 36500) {
      throw ApiException.badRequest("INVALID_RETENTION", "Retention must be 1-36500 days");
    }
    if (!List.of("CREATED", "MODIFIED").contains(trigger) || !List.of("DELETE", "ARCHIVE", "REVIEW").contains(disposition)) {
      throw ApiException.badRequest("INVALID_RETENTION", "Invalid trigger or disposition");
    }
    UUID pid = id == null ? Ids.newId() : id;
    if (id == null) {
      jdbc.update("INSERT INTO retention_policies (id, tenant_id, name, description, retention_days, trigger_event, disposition, "
          + "created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", pid, u.requireTenant(), name, description, days, trigger, disposition, u.userId());
    } else {
      if (jdbc.update("UPDATE retention_policies SET name = ?, description = ?, retention_days = ?, trigger_event = ?, "
          + "disposition = ? WHERE id = ? AND tenant_id = ?", name, description, days, trigger, disposition, id, u.requireTenant()) == 0) {
        throw ApiException.notFound("Retention policy");
      }
      // Recompute retain-until for documents already governed by the policy.
      jdbc.update("UPDATE documents SET retain_until = (CASE WHEN ? = 'CREATED' THEN created_at ELSE updated_at END) "
          + "+ make_interval(days => ?), row_version = row_version + 1 WHERE tenant_id = ? AND retention_policy_id = ?",
          trigger, days, u.requireTenant(), id);
    }
    audit.record(id == null ? "RETENTION_POLICY_CREATED" : "RETENTION_POLICY_UPDATED", "RETENTION_POLICY", pid, null,
        Map.of("name", name, "days", days, "disposition", disposition));
    return policies().stream().filter(p -> p.id().equals(pid)).findFirst().orElseThrow();
  }

  /** Applies a policy to documents (explicit ids and/or a folder subtree). */
  @Transactional
  public int apply(UUID policyId, List<UUID> documentIds, UUID folderId) {
    CurrentUser u = Security.current();
    u.requirePermission("RETENTION_MANAGE");
    UUID tenantId = u.requireTenant();
    PolicyView p = policies().stream().filter(x -> x.id().equals(policyId)).findFirst()
        .orElseThrow(() -> ApiException.notFound("Retention policy"));
    List<UUID> targets = new ArrayList<>(documentIds == null ? List.of() : documentIds);
    if (folderId != null) {
      targets.addAll(jdbc.queryForList("SELECT d.id FROM documents d JOIN folders f ON f.id = d.folder_id WHERE d.tenant_id = ? "
          + "AND (f.id = ? OR ? = ANY(f.ancestor_ids)) AND d.purged_at IS NULL", UUID.class, tenantId, folderId, folderId));
    }
    int n = 0;
    for (UUID docId : targets.stream().distinct().toList()) {
      Document d = documents.load(docId, true);
      Instant base = "CREATED".equals(p.triggerEvent()) ? d.getCreatedAt() : d.getUpdatedAt();
      d.applyRetention(policyId, base.plus(p.retentionDays(), ChronoUnit.DAYS));
      audit.record("RETENTION_APPLIED", "DOCUMENT", docId, docId, Map.of("policy", p.name(), "retainUntil", d.getRetainUntil().toString()));
      n++;
    }
    return n;
  }

  @Transactional
  public void clearRetention(UUID documentId) {
    CurrentUser u = Security.current();
    u.requirePermission("RETENTION_MANAGE");
    Document d = documents.load(documentId, true);
    d.applyRetention(null, null);
    audit.record("RETENTION_CLEARED", "DOCUMENT", documentId, documentId, Map.of());
  }

  // ------------------------------------------------------------------ legal holds

  @Transactional(readOnly = true)
  public List<HoldView> holds() {
    return jdbc.query("SELECT h.*, u.display_name AS cbn, (SELECT count(*) FROM legal_hold_documents x WHERE x.hold_id = h.id) AS n "
            + "FROM legal_holds h JOIN users u ON u.id = h.created_by WHERE h.tenant_id = ? ORDER BY h.created_at DESC",
        (rs, i) -> new HoldView(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("reason"),
            rs.getString("matter_ref"), rs.getString("status"), rs.getObject("created_by", UUID.class), rs.getString("cbn"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("released_at") == null ? null : rs.getTimestamp("released_at").toInstant(), rs.getLong("n")),
        Security.current().requireTenant());
  }

  @Transactional
  public HoldView createHold(String name, String reason, String matterRef) {
    CurrentUser u = Security.current();
    u.requirePermission("RETENTION_MANAGE");
    UUID id = Ids.newId();
    jdbc.update("INSERT INTO legal_holds (id, tenant_id, name, reason, matter_ref, created_by) VALUES (?, ?, ?, ?, ?, ?)",
        id, u.requireTenant(), name, reason, matterRef, u.userId());
    audit.record("LEGAL_HOLD_CREATED", "LEGAL_HOLD", id, null, Map.of("name", name));
    return holds().stream().filter(h -> h.id().equals(id)).findFirst().orElseThrow();
  }

  @Transactional
  public int addToHold(UUID holdId, List<UUID> documentIds) {
    CurrentUser u = Security.current();
    u.requirePermission("RETENTION_MANAGE");
    requireActiveHold(holdId);
    int n = 0;
    for (UUID docId : documentIds) {
      Document d = documents.load(docId, true);
      access.requireDocument(u, d, Permission.READ, "LEGAL_HOLD_ADD");
      int inserted = jdbc.update("INSERT INTO legal_hold_documents (tenant_id, hold_id, document_id, added_by) "
          + "VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING", d.getTenantId(), holdId, docId, u.userId());
      if (inserted == 1) {
        syncHoldCount(docId);
        audit.record("LEGAL_HOLD_APPLIED", "DOCUMENT", docId, docId, Map.of("holdId", holdId.toString()));
        n++;
      }
    }
    return n;
  }

  @Transactional
  public void removeFromHold(UUID holdId, UUID documentId) {
    CurrentUser u = Security.current();
    u.requirePermission("RETENTION_MANAGE");
    if (jdbc.update("DELETE FROM legal_hold_documents WHERE tenant_id = ? AND hold_id = ? AND document_id = ?",
        u.requireTenant(), holdId, documentId) == 1) {
      syncHoldCount(documentId);
      audit.record("LEGAL_HOLD_REMOVED", "DOCUMENT", documentId, documentId, Map.of("holdId", holdId.toString()));
    }
  }

  @Transactional
  public HoldView release(UUID holdId) {
    CurrentUser u = Security.current();
    u.requirePermission("RETENTION_MANAGE");
    requireActiveHold(holdId);
    List<UUID> docs = jdbc.queryForList("SELECT document_id FROM legal_hold_documents WHERE hold_id = ?", UUID.class, holdId);
    jdbc.update("UPDATE legal_holds SET status = 'RELEASED', released_by = ?, released_at = NOW() WHERE id = ?", u.userId(), holdId);
    jdbc.update("DELETE FROM legal_hold_documents WHERE hold_id = ?", holdId);
    docs.forEach(this::syncHoldCount);
    audit.record("LEGAL_HOLD_RELEASED", "LEGAL_HOLD", holdId, null, Map.of("documents", docs.size()));
    return holds().stream().filter(h -> h.id().equals(holdId)).findFirst().orElseThrow();
  }

  @Transactional(readOnly = true)
  public List<HoldDocument> holdDocuments(UUID holdId) {
    return jdbc.query("SELECT d.id, d.name, d.status, x.added_at FROM legal_hold_documents x JOIN documents d ON d.id = x.document_id "
            + "WHERE x.tenant_id = ? AND x.hold_id = ? ORDER BY d.name",
        (rs, i) -> new HoldDocument(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant()),
        Security.current().requireTenant(), holdId);
  }

  private void requireActiveHold(UUID holdId) {
    String status = jdbc.query("SELECT status FROM legal_holds WHERE id = ? AND tenant_id = ?",
        rs -> rs.next() ? rs.getString(1) : null, holdId, Security.current().requireTenant());
    if (status == null) {
      throw ApiException.notFound("Legal hold");
    }
    if (!"ACTIVE".equals(status)) {
      throw ApiException.conflict("HOLD_RELEASED", "Legal hold has been released");
    }
  }

  private void syncHoldCount(UUID documentId) {
    jdbc.update("UPDATE documents SET legal_hold_count = (SELECT count(*) FROM legal_hold_documents x JOIN legal_holds h "
        + "ON h.id = x.hold_id WHERE x.document_id = ? AND h.status = 'ACTIVE'), row_version = row_version + 1 WHERE id = ?",
        documentId, documentId);
  }

  // ------------------------------------------------------------------ disposition

  /** Runs disposition for the current tenant (admin trigger). */
  public RunResult runForCurrentTenant() {
    CurrentUser u = Security.current();
    u.requirePermission("RETENTION_MANAGE");
    return runForTenant(u.requireTenant());
  }

  @Scheduled(cron = "${ecm.retention.enforcement-cron:0 15 2 * * *}")
  public void scheduled() {
    lock.runExclusive("retention-enforcement", java.time.Duration.ofHours(2), () -> {
      List<UUID> tenants = TenantContext.callAsSystem(() -> tx.execute(s ->
          jdbc.queryForList("SELECT id FROM tenants WHERE status = 'ACTIVE'", UUID.class)));
      for (UUID t : tenants) {
        RunResult r = runForTenant(t);
        if (r.deleted() + r.archived() + r.reviewNotified() + r.trashPurged() > 0) {
          log.info("Retention run for tenant {}: {}", t, r);
        }
      }
    });
  }

  public RunResult runForTenant(UUID tenantId) {
    int[] counts = new int[4];
    List<Map<String, Object>> due = TenantContext.callAs(tenantId, () -> tx.execute(s -> jdbc.queryForList(
        "SELECT d.id, p.disposition, p.name AS policy FROM documents d JOIN retention_policies p ON p.id = d.retention_policy_id "
            + "WHERE d.tenant_id = ? AND d.retain_until < NOW() AND d.legal_hold_count = 0 AND d.purged_at IS NULL "
            + "AND d.status <> 'IN_REVIEW' LIMIT 1000", tenantId)));
    for (Map<String, Object> row : due) {
      UUID docId = (UUID) row.get("id");
      String disposition = (String) row.get("disposition");
      try {
        TenantContext.runAs(tenantId, () -> tx.executeWithoutResult(s -> {
          Document d = documentRepo.findForUpdate(docId).orElseThrow();
          Map<String, Object> details = new LinkedHashMap<>(Map.of("policy", row.get("policy"), "disposition", disposition));
          switch (disposition) {
            case "DELETE" -> {
              documents.purgeInternal(d, "retention");
              counts[0]++;
            }
            case "ARCHIVE" -> {
              d.setStatus(DocumentStatus.ARCHIVED);
              d.applyRetention(null, null);
              outbox.publish(Topics.DOCUMENT_UPDATED, tenantId, docId, null, Map.of("reason", "archived"));
              counts[1]++;
            }
            default -> {
              notifications.notify(tenantId, d.getOwnerId(), "RETENTION_REVIEW", "Retention review due: " + d.getName(),
                  "The retention period has ended; review and dispose of the record.", "/documents/" + docId);
              d.applyRetention(null, null);
              counts[2]++;
            }
          }
          audit.recordSystem(tenantId, "retention-service", "RETENTION_DISPOSITION", "DOCUMENT", docId, docId, details);
        }));
      } catch (RuntimeException e) {
        log.warn("Disposition of {} failed: {}", docId, e.getMessage());
      }
    }
    Timestamp cutoff = Timestamp.from(Instant.now().minus(props.getRetention().getTrashRetention()));
    List<UUID> trash = TenantContext.callAs(tenantId, () -> tx.execute(s -> jdbc.queryForList(
        "SELECT id FROM documents WHERE tenant_id = ? AND deleted_at < ? AND purged_at IS NULL AND legal_hold_count = 0 "
            + "AND (retain_until IS NULL OR retain_until < NOW()) LIMIT 1000", UUID.class, tenantId, cutoff)));
    for (UUID docId : trash) {
      try {
        TenantContext.runAs(tenantId, () -> tx.executeWithoutResult(s -> {
          Document d = documentRepo.findForUpdate(docId).orElseThrow();
          documents.purgeInternal(d, "trash-expiry");
          audit.recordSystem(tenantId, "retention-service", "TRASH_PURGED", "DOCUMENT", docId, docId, Map.of());
          counts[3]++;
        }));
      } catch (RuntimeException e) {
        log.warn("Trash purge of {} failed: {}", docId, e.getMessage());
      }
    }
    return new RunResult(counts[0], counts[1], counts[2], counts[3]);
  }
}

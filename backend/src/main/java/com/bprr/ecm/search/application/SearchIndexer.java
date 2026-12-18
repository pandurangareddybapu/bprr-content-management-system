package com.bprr.ecm.search.application;

import com.bprr.ecm.common.tenant.TenantContext;
import jakarta.annotation.PostConstruct;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Maintains the search projection: always the {@code search_documents} table
 * (rebuild ledger and PostgreSQL engine index) and the configured engine.
 */
@Service
public class SearchIndexer {
  private static final Logger log = LoggerFactory.getLogger(SearchIndexer.class);

  private final SearchProjectionBuilder builder;
  private final SearchEngine engine;
  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final com.bprr.ecm.common.db.SchedulerLock lock;

  public SearchIndexer(SearchProjectionBuilder builder, SearchEngine engine, JdbcTemplate jdbc, TransactionTemplate tx,
                       com.bprr.ecm.common.db.SchedulerLock lock) {
    this.lock = lock;
    this.builder = builder;
    this.engine = engine;
    this.jdbc = jdbc;
    this.tx = tx;
  }

  @PostConstruct
  void init() {
    engine.ensureReady();
  }

  /** Re-projects one document from authoritative data (idempotent). */
  @Transactional
  public boolean reindex(UUID documentId) {
    SearchModels.SearchDocument doc = builder.withRelations(builder.build(documentId));
    UUID tenantId = TenantContext.requireTenantId();
    if (doc == null) {
      jdbc.update("DELETE FROM search_documents WHERE document_id = ?", documentId);
      engine.delete(tenantId, documentId);
      return false;
    }
    String content = doc.content();
    if (content != null && content.length() > 500_000) {
      content = content.substring(0, 500_000);
    }
    jdbc.update("INSERT INTO search_documents (document_id, tenant_id, name, description, tags_text, metadata_text, "
            + "content_text, indexed_version, indexed_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW()) "
            + "ON CONFLICT (document_id) DO UPDATE SET name = EXCLUDED.name, description = EXCLUDED.description, "
            + "tags_text = EXCLUDED.tags_text, metadata_text = EXCLUDED.metadata_text, content_text = EXCLUDED.content_text, "
            + "indexed_version = EXCLUDED.indexed_version, indexed_at = NOW()",
        documentId, doc.tenantId(), doc.name(), doc.description(), String.join(" ", doc.tags()), doc.metadataText(),
        content, doc.versionNumber());
    engine.index(doc);
    return true;
  }

  @Transactional
  public void remove(UUID tenantId, UUID documentId) {
    jdbc.update("DELETE FROM search_documents WHERE document_id = ?", documentId);
    engine.delete(tenantId, documentId);
  }

  /** Rebuilds the projection for a whole tenant (admin operation / disaster recovery). */
  public int rebuildTenant(UUID tenantId) {
    List<UUID> ids = TenantContext.callAs(tenantId, () -> tx.execute(s -> jdbc.queryForList(
        "SELECT id FROM documents WHERE tenant_id = ? AND purged_at IS NULL", UUID.class, tenantId)));
    int n = 0;
    for (UUID id : ids) {
      try {
        Boolean ok = TenantContext.callAs(tenantId, () -> tx.execute(s -> reindex(id)));
        if (Boolean.TRUE.equals(ok)) {
          n++;
        }
      } catch (RuntimeException e) {
        log.warn("Reindex of {} failed: {}", id, e.getMessage());
      }
    }
    return n;
  }

  /** Nightly reconciliation: re-projects documents changed after their last indexing or missing from the index. */
  @Scheduled(cron = "${ecm.search.reconcile-cron:0 30 3 * * *}")
  public void reconcile() {
    lock.runExclusive("search-reconcile", java.time.Duration.ofHours(1), this::reconcileNow);
  }

  public void reconcileNow() {
    List<UUID[]> stale = TenantContext.callAsSystem(() -> tx.execute(s -> jdbc.query(
        "SELECT d.id, d.tenant_id FROM documents d LEFT JOIN search_documents sd ON sd.document_id = d.id "
            + "WHERE d.deleted_at IS NULL AND d.purged_at IS NULL AND d.current_version_id IS NOT NULL "
            + "AND (sd.document_id IS NULL OR sd.indexed_at < d.updated_at) LIMIT 10000",
        (rs, i) -> new UUID[] {rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)})));
    for (UUID[] row : stale) {
      try {
        TenantContext.runAs(row[1], () -> tx.executeWithoutResult(s -> reindex(row[0])));
      } catch (RuntimeException e) {
        log.warn("Reconcile of {} failed: {}", row[0], e.getMessage());
      }
    }
    if (!stale.isEmpty()) {
      log.info("Search reconciliation re-projected {} documents", stale.size());
    }
  }
}

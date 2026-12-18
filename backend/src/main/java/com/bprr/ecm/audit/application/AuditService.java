package com.bprr.ecm.audit.application;

import com.bprr.ecm.common.security.CurrentUser;
import com.bprr.ecm.common.security.Security;
import com.bprr.ecm.common.tenant.TenantContext;
import com.bprr.ecm.common.util.Ids;
import com.bprr.ecm.common.util.Json;
import com.bprr.ecm.common.web.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Append-only audit trail. Successful actions are recorded in the caller's transaction. */
@Service
public class AuditService {
  private final JdbcTemplate jdbc;
  private final org.springframework.transaction.support.TransactionTemplate requiresNew;

  public AuditService(JdbcTemplate jdbc, org.springframework.transaction.PlatformTransactionManager tm) {
    this.jdbc = jdbc;
    this.requiresNew = new org.springframework.transaction.support.TransactionTemplate(tm);
    this.requiresNew.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  @Transactional(propagation = Propagation.REQUIRED)
  public void record(String action, String resourceType, UUID resourceId, UUID documentId, Map<String, Object> details) {
    CurrentUser u = Security.currentOrNull();
    insert(TenantContext.requireTenantId(), u == null ? null : u.userId(), u == null ? "system" : u.username(),
        action, resourceType, resourceId, documentId, "SUCCESS", details);
  }

  /** Records a denied or failed attempt in its own transaction so it survives the caller's rollback. */
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void recordDenied(String action, String resourceType, UUID resourceId, UUID documentId, String reason) {
    CurrentUser u = Security.currentOrNull();
    UUID tenantId = TenantContext.tenantId();
    if (tenantId == null) {
      return;
    }
    insert(tenantId, u == null ? null : u.userId(), u == null ? "anonymous" : u.username(),
        action, resourceType, resourceId, documentId, "DENIED", Map.of("reason", reason));
  }

  /** For workers and system jobs (no interactive user). */
  @Transactional(propagation = Propagation.REQUIRED)
  public void recordSystem(UUID tenantId, String actorName, String action, String resourceType, UUID resourceId,
                           UUID documentId, Map<String, Object> details) {
    insert(tenantId, null, actorName, action, resourceType, resourceId, documentId, "SUCCESS", details);
  }

  /** For anonymous public-share access. */
  @Transactional(propagation = Propagation.REQUIRED)
  public void recordAnonymous(UUID tenantId, String action, UUID documentId, Map<String, Object> details) {
    insert(tenantId, null, "public-link", action, "DOCUMENT", documentId, documentId, "SUCCESS", details);
  }

  private void insert(UUID tenantId, UUID actorId, String actorName, String action, String resourceType,
                      UUID resourceId, UUID documentId, String outcome, Map<String, Object> details) {
    if (org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
      // read-only use cases (search, listings) still produce audit records, in their own transaction
      requiresNew.executeWithoutResult(s -> doInsert(tenantId, actorId, actorName, action, resourceType, resourceId,
          documentId, outcome, details));
      return;
    }
    doInsert(tenantId, actorId, actorName, action, resourceType, resourceId, documentId, outcome, details);
  }

  private void doInsert(UUID tenantId, UUID actorId, String actorName, String action, String resourceType,
                        UUID resourceId, UUID documentId, String outcome, Map<String, Object> details) {
    String ip = null;
    String ua = null;
    if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
      HttpServletRequest req = attrs.getRequest();
      String fwd = req.getHeader("X-Forwarded-For");
      ip = fwd != null ? fwd.split(",")[0].trim() : req.getRemoteAddr();
      ua = req.getHeader("User-Agent");
      if (ua != null && ua.length() > 500) {
        ua = ua.substring(0, 500);
      }
    }
    jdbc.update("INSERT INTO audit_events (id, tenant_id, actor_id, actor_name, action, resource_type, resource_id, "
            + "document_id, outcome, details, client_ip, user_agent, correlation_id) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)",
        Ids.newId(), tenantId, actorId, actorName, action, resourceType, resourceId, documentId, outcome,
        Json.write(details == null ? Map.of() : details), ip, ua, MDC.get(CorrelationIdFilter.MDC_KEY));
  }
}

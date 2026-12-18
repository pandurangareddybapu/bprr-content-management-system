package com.bprr.ecm.audit.api;

import com.bprr.ecm.audit.application.AuditQueryService;
import com.bprr.ecm.common.api.PageResponse;
import com.bprr.ecm.common.security.CurrentUser;
import com.bprr.ecm.common.security.Security;
import com.bprr.ecm.common.tenant.TenantContext;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
@RequestMapping("/api/v1")
public class AuditController {
  private final AuditQueryService audit;

  public AuditController(AuditQueryService audit) {
    this.audit = audit;
  }

  @GetMapping("/documents/{id}/audit")
  public PageResponse<AuditQueryService.AuditView> documentAudit(@PathVariable UUID id,
                                                                 @RequestParam(required = false) String cursor,
                                                                 @RequestParam(required = false) Integer limit) {
    return audit.forDocument(id, cursor, limit);
  }

  @GetMapping("/audit")
  public PageResponse<AuditQueryService.AuditView> search(@RequestParam(required = false) UUID actorId,
                                                          @RequestParam(required = false) String action,
                                                          @RequestParam(required = false) String resourceType,
                                                          @RequestParam(required = false) UUID documentId,
                                                          @RequestParam(required = false) String outcome,
                                                          @RequestParam(required = false) Instant from,
                                                          @RequestParam(required = false) Instant to,
                                                          @RequestParam(required = false) String cursor,
                                                          @RequestParam(required = false) Integer limit) {
    return audit.search(new AuditQueryService.Filter(actorId, action, resourceType, documentId, outcome, from, to),
        cursor, limit);
  }

  @GetMapping("/audit/export")
  public ResponseEntity<StreamingResponseBody> export(@RequestParam(required = false) Instant from,
                                                      @RequestParam(required = false) Instant to,
                                                      @RequestParam(required = false) String action) {
    CurrentUser user = Security.current();
    user.requirePermission("AUDIT_READ");
    UUID tenantId = user.requireTenant();
    AuditQueryService.Filter filter = new AuditQueryService.Filter(null, action, null, null, null, from, to);
    StreamingResponseBody body = out -> {
      Security.set(user);
      TenantContext.set(tenantId);
      try {
        audit.export(filter, out);
      } finally {
        Security.clear();
        TenantContext.clear();
      }
    };
    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"audit-" + Instant.now().toString().replace(':', '-') + ".ndjson\"")
        .contentType(MediaType.parseMediaType("application/x-ndjson"))
        .body(body);
  }
}

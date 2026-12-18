package com.bprr.ecm.access.application;

import com.bprr.ecm.access.domain.Permission;
import com.bprr.ecm.audit.application.AuditService;
import com.bprr.ecm.common.api.ApiException;
import com.bprr.ecm.common.security.CurrentUser;
import com.bprr.ecm.content.domain.Document;
import com.bprr.ecm.content.domain.Folder;
import java.sql.Array;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Service;

/**
 * Document-level authorization: RBAC permissions + ACL entries inherited along
 * {@code acl_path} + ownership + user shares. The same predicate is used for
 * single-resource checks, listings and search trimming so every access path
 * (API, search, preview, download, streaming) enforces one model.
 */
@Service
public class AccessService {

  private final JdbcTemplate jdbc;
  private final PolicyDecisionPort policy;
  private final AuditService audit;

  public AccessService(JdbcTemplate jdbc, PolicyDecisionPort policy, AuditService audit) {
    this.jdbc = jdbc;
    this.policy = policy;
    this.audit = audit;
  }

  /** Principal identifiers of the user: self, roles, department (+ ancestors) and the tenant. */
  public record Principals(UUID userId, UUID tenantId, UUID[] roleIds, UUID[] departmentIds, boolean readAll,
                           boolean admin) {}

  public Principals principals(CurrentUser u) {
    List<UUID> depts = new ArrayList<>();
    if (u.departmentId() != null) {
      depts.addAll(jdbc.queryForList(
          "WITH RECURSIVE up AS (SELECT id, parent_id FROM departments WHERE id = ? AND tenant_id = ? "
              + "UNION ALL SELECT d.id, d.parent_id FROM departments d JOIN up ON d.id = up.parent_id) SELECT id FROM up",
          UUID.class, u.departmentId(), u.requireTenant()));
    }
    return new Principals(u.userId(), u.requireTenant(), u.roleIds().toArray(new UUID[0]), depts.toArray(new UUID[0]),
        u.hasPermission("DOCUMENT_READ_ALL"), u.isTenantAdmin());
  }

  /**
   * SQL predicate granting READ on documents aliased {@code alias}. Bind with
   * {@link #bind(MapSqlParameterSource, Principals)}.
   */
  public static String readPredicate(String alias) {
    return "(:acc_bypass OR " + alias + ".owner_id = :acc_user "
        + "OR EXISTS (SELECT 1 FROM acl_entries a WHERE a.tenant_id = " + alias + ".tenant_id "
        + "AND a.resource_id = ANY(" + alias + ".acl_path) AND " + principalMatch("a") + ") "
        + "OR EXISTS (SELECT 1 FROM document_shares s WHERE s.tenant_id = " + alias + ".tenant_id "
        + "AND s.document_id = " + alias + ".id AND s.share_type = 'USER' AND s.shared_with_user_id = :acc_user "
        + "AND s.revoked_at IS NULL AND (s.expires_at IS NULL OR s.expires_at > NOW())))";
  }

  /** SQL predicate granting READ on folders aliased {@code alias}. */
  public static String folderReadPredicate(String alias) {
    return "(:acc_bypass OR " + alias + ".owner_id = :acc_user "
        + "OR EXISTS (SELECT 1 FROM acl_entries a WHERE a.tenant_id = " + alias + ".tenant_id "
        + "AND a.resource_id = ANY(" + alias + ".acl_path) AND " + principalMatch("a") + "))";
  }

  private static String principalMatch(String a) {
    return "((" + a + ".principal_type = 'USER' AND " + a + ".principal_id = :acc_user) "
        + "OR (" + a + ".principal_type = 'ROLE' AND " + a + ".principal_id = ANY(:acc_roles)) "
        + "OR (" + a + ".principal_type = 'DEPARTMENT' AND " + a + ".principal_id = ANY(:acc_depts)) "
        + "OR (" + a + ".principal_type = 'TENANT' AND " + a + ".principal_id = :acc_tenant))";
  }

  public MapSqlParameterSource bind(MapSqlParameterSource params, Principals p) {
    return params.addValue("acc_bypass", p.admin() || p.readAll())
        .addValue("acc_user", p.userId())
        .addValue("acc_tenant", p.tenantId())
        .addValue("acc_roles", sqlArray(p.roleIds()))
        .addValue("acc_depts", sqlArray(p.departmentIds()));
  }

  private Array sqlArray(UUID[] ids) {
    return jdbc.execute((java.sql.Connection c) -> c.createArrayOf("uuid", ids));
  }

  /** Resource ids on which the user holds any ACL entry (used for search-engine pre-filtering). */
  public List<UUID> aclResourceIds(Principals p) {
    return jdbc.queryForList("SELECT DISTINCT resource_id FROM acl_entries a WHERE a.tenant_id = ? AND ("
            + "(a.principal_type = 'USER' AND a.principal_id = ?) OR (a.principal_type = 'ROLE' AND a.principal_id = ANY(?)) "
            + "OR (a.principal_type = 'DEPARTMENT' AND a.principal_id = ANY(?)) OR (a.principal_type = 'TENANT' AND a.principal_id = ?))",
        UUID.class, p.tenantId(), p.userId(), sqlArray(p.roleIds()), sqlArray(p.departmentIds()), p.tenantId());
  }

  // ------------------------------------------------------------------ effective permission

  public Permission documentPermission(CurrentUser u, Document d) {
    if (!d.getTenantId().equals(u.tenantId())) {
      return Permission.NONE;
    }
    if (u.isTenantAdmin() || d.getOwnerId().equals(u.userId())) {
      return Permission.MANAGE;
    }
    Principals p = principals(u);
    int level = aclLevel(p, d.getAclPath());
    Integer share = jdbc.queryForObject(
        "SELECT coalesce(max(CASE permission WHEN 'READ' THEN 1 WHEN 'WRITE' THEN 2 END), 0) FROM document_shares "
            + "WHERE tenant_id = ? AND document_id = ? AND share_type = 'USER' AND shared_with_user_id = ? "
            + "AND revoked_at IS NULL AND (expires_at IS NULL OR expires_at > NOW())",
        Integer.class, d.getTenantId(), d.getId(), u.userId());
    level = Math.max(level, share == null ? 0 : share);
    if (level == 0 && hasPendingReviewTask(p, d.getId())) {
      // reviewers assigned in an active workflow may read the document under review
      level = Permission.READ.level();
    }
    if (p.readAll()) {
      level = Math.max(level, Permission.READ.level());
    }
    return Permission.ofLevel(level);
  }

  public Permission folderPermission(CurrentUser u, Folder f) {
    if (!f.getTenantId().equals(u.tenantId())) {
      return Permission.NONE;
    }
    if (u.isTenantAdmin() || f.getOwnerId().equals(u.userId())) {
      return Permission.MANAGE;
    }
    Principals p = principals(u);
    int level = aclLevel(p, f.getAclPath());
    if (p.readAll()) {
      level = Math.max(level, Permission.READ.level());
    }
    return Permission.ofLevel(level);
  }

  private boolean hasPendingReviewTask(Principals p, UUID documentId) {
    Integer n = jdbc.queryForObject("SELECT count(*) FROM workflow_tasks t JOIN workflow_instances i ON i.id = t.instance_id "
            + "WHERE i.tenant_id = ? AND i.document_id = ? AND i.status = 'IN_PROGRESS' AND t.status = 'PENDING' AND ("
            + "(t.assignee_type = 'USER' AND t.assignee_id = ?) OR (t.assignee_type = 'ROLE' AND t.assignee_id = ANY(?)) "
            + "OR (t.assignee_type = 'DEPARTMENT' AND t.assignee_id = ANY(?)))",
        Integer.class, p.tenantId(), documentId, p.userId(), sqlArray(p.roleIds()), sqlArray(p.departmentIds()));
    return n != null && n > 0;
  }

  private int aclLevel(Principals p, UUID[] aclPath) {
    if (aclPath == null || aclPath.length == 0) {
      return 0;
    }
    Integer level = jdbc.queryForObject(
        "SELECT coalesce(max(CASE a.permission WHEN 'READ' THEN 1 WHEN 'WRITE' THEN 2 WHEN 'MANAGE' THEN 3 END), 0) "
            + "FROM acl_entries a WHERE a.tenant_id = ? AND a.resource_id = ANY(?) AND ("
            + "(a.principal_type = 'USER' AND a.principal_id = ?) OR (a.principal_type = 'ROLE' AND a.principal_id = ANY(?)) "
            + "OR (a.principal_type = 'DEPARTMENT' AND a.principal_id = ANY(?)) OR (a.principal_type = 'TENANT' AND a.principal_id = ?))",
        Integer.class, p.tenantId(), sqlArray(aclPath), p.userId(), sqlArray(p.roleIds()), sqlArray(p.departmentIds()),
        p.tenantId());
    return level == null ? 0 : level;
  }

  /**
   * Enforces a permission. Callers without READ get 404 so resource existence is
   * not disclosed; callers with READ but insufficient rights get 403.
   */
  public Permission requireDocument(CurrentUser u, Document d, Permission needed, String action) {
    Permission has = documentPermission(u, d);
    if (!has.includes(needed)) {
      audit.recordDenied(action, "DOCUMENT", d.getId(), d.getId(), "requires " + needed + ", has " + has);
      if (!has.includes(Permission.READ)) {
        throw ApiException.notFound("Document");
      }
      throw ApiException.forbidden("Requires " + needed + " permission on the document");
    }
    abac(u, action, Map.of("resourceType", "DOCUMENT", "resourceId", d.getId().toString(),
        "status", d.getStatus().name(), "departmentId", String.valueOf(d.getDepartmentId()),
        "category", d.getContentCategory().name(), "permission", has.name()));
    return has;
  }

  public Permission requireFolder(CurrentUser u, Folder f, Permission needed, String action) {
    Permission has = folderPermission(u, f);
    if (!has.includes(needed)) {
      audit.recordDenied(action, "FOLDER", f.getId(), null, "requires " + needed + ", has " + has);
      if (!has.includes(Permission.READ)) {
        throw ApiException.notFound("Folder");
      }
      throw ApiException.forbidden("Requires " + needed + " permission on the folder");
    }
    abac(u, action, Map.of("resourceType", "FOLDER", "resourceId", f.getId().toString(), "permission", has.name()));
    return has;
  }

  private void abac(CurrentUser u, String action, Map<String, Object> resource) {
    Map<String, Object> input = new HashMap<>();
    input.put("user", Map.of("id", u.userId().toString(), "tenantId", String.valueOf(u.tenantId()),
        "departmentId", String.valueOf(u.departmentId()), "permissions", Set.copyOf(u.permissions())));
    input.put("resource", resource);
    if (!policy.allow(action, input)) {
      audit.recordDenied(action, String.valueOf(resource.get("resourceType")),
          UUID.fromString(resource.get("resourceId").toString()), null, "policy denied");
      throw ApiException.forbidden("Denied by policy");
    }
  }
}

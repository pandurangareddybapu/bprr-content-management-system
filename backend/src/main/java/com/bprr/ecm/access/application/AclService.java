package com.bprr.ecm.access.application;

import com.bprr.ecm.common.api.ApiException;
import com.bprr.ecm.common.util.Ids;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads and replaces ACL entries on folders and documents. */
@Service
public class AclService {

  public record AclEntryInput(String principalType, UUID principalId, String permission) {}
  public record AclEntryView(UUID id, String principalType, UUID principalId, String principalName, String permission,
                             boolean inherited, UUID sourceId, String sourceName) {}
  public record AclView(boolean inheritAcl, List<AclEntryView> entries) {}

  private static final Set<String> PRINCIPALS = Set.of("USER", "ROLE", "DEPARTMENT", "TENANT");
  private static final Set<String> PERMISSIONS = Set.of("READ", "WRITE", "MANAGE");

  private final JdbcTemplate jdbc;

  public AclService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Transactional(readOnly = true)
  public AclView view(UUID tenantId, UUID resourceId, UUID[] aclPath, boolean inheritAcl) {
    UUID[] path = aclPath == null || aclPath.length == 0 ? new UUID[] {resourceId} : aclPath;
    List<AclEntryView> entries = jdbc.query(
        "SELECT a.id, a.principal_type, a.principal_id, a.permission, a.resource_id, "
            + "CASE a.principal_type WHEN 'USER' THEN (SELECT display_name FROM users WHERE id = a.principal_id) "
            + "WHEN 'ROLE' THEN (SELECT name FROM roles WHERE id = a.principal_id) "
            + "WHEN 'DEPARTMENT' THEN (SELECT name FROM departments WHERE id = a.principal_id) "
            + "ELSE 'Everyone in tenant' END AS pname, "
            + "coalesce((SELECT name FROM folders WHERE id = a.resource_id), (SELECT name FROM documents WHERE id = a.resource_id)) AS sname "
            + "FROM acl_entries a WHERE a.tenant_id = ? AND a.resource_id = ANY(?) ORDER BY a.resource_id = ? DESC, pname",
        (rs, i) -> {
          UUID src = rs.getObject("resource_id", UUID.class);
          return new AclEntryView(rs.getObject("id", UUID.class), rs.getString("principal_type"),
              rs.getObject("principal_id", UUID.class), rs.getString("pname"), rs.getString("permission"),
              !src.equals(resourceId), src, rs.getString("sname"));
        },
        tenantId, jdbc.execute((java.sql.Connection c) -> c.createArrayOf("uuid", path)), resourceId);
    return new AclView(inheritAcl, entries);
  }

  /** Replaces the direct entries of a resource. */
  @Transactional
  public void replace(UUID tenantId, String resourceType, UUID resourceId, List<AclEntryInput> entries, UUID actor) {
    for (AclEntryInput e : entries) {
      if (!PRINCIPALS.contains(e.principalType()) || !PERMISSIONS.contains(e.permission()) || e.principalId() == null) {
        throw ApiException.badRequest("INVALID_ACL", "Invalid ACL entry " + e);
      }
      validatePrincipal(tenantId, e);
    }
    long distinct = entries.stream().map(e -> e.principalType() + ":" + e.principalId()).distinct().count();
    if (distinct != entries.size()) {
      throw ApiException.badRequest("INVALID_ACL", "Duplicate principal in ACL");
    }
    jdbc.update("DELETE FROM acl_entries WHERE tenant_id = ? AND resource_id = ?", tenantId, resourceId);
    for (AclEntryInput e : entries) {
      jdbc.update("INSERT INTO acl_entries (id, tenant_id, resource_type, resource_id, principal_type, principal_id, "
              + "permission, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
          Ids.newId(), tenantId, resourceType, resourceId, e.principalType(), e.principalId(), e.permission(), actor);
    }
  }

  @Transactional
  public void grant(UUID tenantId, String resourceType, UUID resourceId, String principalType, UUID principalId,
                    String permission, UUID actor) {
    jdbc.update("INSERT INTO acl_entries (id, tenant_id, resource_type, resource_id, principal_type, principal_id, "
            + "permission, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
            + "ON CONFLICT (tenant_id, resource_id, principal_type, principal_id) DO UPDATE SET permission = EXCLUDED.permission",
        Ids.newId(), tenantId, resourceType, resourceId, principalType, principalId, permission, actor);
  }

  private void validatePrincipal(UUID tenantId, AclEntryInput e) {
    String sql = switch (e.principalType()) {
      case "USER" -> "SELECT count(*) FROM tenant_memberships WHERE tenant_id = ? AND user_id = ?";
      case "ROLE" -> "SELECT count(*) FROM roles WHERE tenant_id = ? AND id = ?";
      case "DEPARTMENT" -> "SELECT count(*) FROM departments WHERE tenant_id = ? AND id = ?";
      default -> null;
    };
    if (sql == null) {
      if (!e.principalId().equals(tenantId)) {
        throw ApiException.badRequest("INVALID_ACL", "TENANT principal must be the current tenant id");
      }
      return;
    }
    Integer n = jdbc.queryForObject(sql, Integer.class, tenantId, e.principalId());
    if (n == null || n == 0) {
      throw ApiException.badRequest("INVALID_ACL", "Unknown principal " + e.principalType() + " " + e.principalId());
    }
  }

  public static String pathToString(UUID[] path) {
    return Arrays.toString(path);
  }
}

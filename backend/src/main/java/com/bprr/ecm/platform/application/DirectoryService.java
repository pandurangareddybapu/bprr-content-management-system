package com.bprr.ecm.platform.application;

import com.bprr.ecm.audit.application.AuditService;
import com.bprr.ecm.common.api.ApiException;
import com.bprr.ecm.common.security.CurrentUser;
import com.bprr.ecm.common.security.Security;
import com.bprr.ecm.common.util.Ids;
import com.bprr.ecm.platform.domain.Tenant;
import com.bprr.ecm.platform.domain.User;
import com.bprr.ecm.platform.infrastructure.TenantRepository;
import com.bprr.ecm.platform.infrastructure.UserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Tenants, users, memberships, departments and roles (platform core domain). */
@Service
public class DirectoryService {

  public record TenantView(UUID id, String name, String slug, String status, Long storageQuotaBytes, Instant createdAt) {}
  public record MembershipView(UUID tenantId, String tenantName, String tenantSlug) {}
  public record MeView(UUID id, String username, String displayName, String email, boolean platformAdmin,
                       UUID tenantId, UUID departmentId, Set<UUID> roleIds, Set<String> permissions,
                       List<MembershipView> tenants) {}
  public record UserView(UUID id, String username, String displayName, String email, String status,
                         String membershipStatus, UUID departmentId, String departmentName,
                         List<RoleRef> roles, Instant createdAt, Instant lastLoginAt) {}
  public record RoleRef(UUID id, String name) {}
  public record DepartmentView(UUID id, UUID parentId, String name, long memberCount) {}
  public record RoleView(UUID id, String name, String description, boolean systemRole, List<String> permissions,
                         long memberCount) {}
  public record PermissionView(String code, String description) {}

  public static final Map<String, List<String>> DEFAULT_ROLES = new LinkedHashMap<>();
  static {
    DEFAULT_ROLES.put("Tenant Administrator", List.of("TENANT_ADMIN"));
    DEFAULT_ROLES.put("Contributor", List.of("DOCUMENT_CREATE"));
    DEFAULT_ROLES.put("Reader", List.of());
    DEFAULT_ROLES.put("Records Manager", List.of("RETENTION_MANAGE", "DOCUMENT_READ_ALL", "AUDIT_READ", "METADATA_MANAGE"));
    DEFAULT_ROLES.put("Workflow Manager", List.of("WORKFLOW_MANAGE", "DOCUMENT_CREATE"));
    DEFAULT_ROLES.put("Auditor", List.of("AUDIT_READ", "DOCUMENT_READ_ALL"));
  }

  private final TenantRepository tenants;
  private final UserRepository users;
  private final JdbcTemplate jdbc;
  private final PasswordEncoder encoder;
  private final AuditService audit;

  public DirectoryService(TenantRepository tenants, UserRepository users, JdbcTemplate jdbc,
                          PasswordEncoder encoder, AuditService audit) {
    this.tenants = tenants;
    this.users = users;
    this.jdbc = jdbc;
    this.encoder = encoder;
    this.audit = audit;
  }

  // ---------------------------------------------------------------- me

  @Transactional(readOnly = true)
  public MeView me() {
    CurrentUser u = Security.current();
    List<MembershipView> memberships = jdbc.query(
        "SELECT t.id, t.name, t.slug FROM tenant_memberships m JOIN tenants t ON t.id = m.tenant_id "
            + "WHERE m.user_id = ? AND m.status = 'ACTIVE' AND t.status = 'ACTIVE' ORDER BY t.name",
        (rs, i) -> new MembershipView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)), u.userId());
    if (u.platformAdmin()) {
      List<MembershipView> all = new ArrayList<>(memberships);
      for (Tenant t : tenants.findAll()) {
        if (t.isActive() && all.stream().noneMatch(m -> m.tenantId().equals(t.getId()))) {
          all.add(new MembershipView(t.getId(), t.getName(), t.getSlug()));
        }
      }
      memberships = all;
    }
    return new MeView(u.userId(), u.username(), u.displayName(), u.email(), u.platformAdmin(), u.tenantId(),
        u.departmentId(), u.roleIds(), u.permissions(), memberships);
  }

  // ---------------------------------------------------------------- tenants

  @Transactional
  public TenantView createTenant(String name, String slug, Long quota, UUID adminUserId) {
    CurrentUser u = Security.current();
    if (!u.platformAdmin()) {
      throw ApiException.forbidden("Only platform administrators can create tenants");
    }
    if (!slug.matches("[a-z0-9][a-z0-9-]{1,98}")) {
      throw ApiException.badRequest("INVALID_SLUG", "Slug must be lowercase letters, digits and dashes");
    }
    if (tenants.findBySlug(slug).isPresent()) {
      throw ApiException.conflict("DUPLICATE", "Tenant slug already exists");
    }
    Tenant t = tenants.saveAndFlush(new Tenant(Ids.newId(), name, slug, quota));
    Map<String, UUID> roles = createDefaultRoles(t.getId());
    UUID admin = adminUserId != null ? adminUserId : u.userId();
    addMembership(t.getId(), admin, null, List.of(roles.get("Tenant Administrator")));
    return view(t);
  }

  /** Creates the standard role set for a new tenant; returns role ids by name. */
  @Transactional
  public Map<String, UUID> createDefaultRoles(UUID tenantId) {
    Map<String, UUID> ids = new LinkedHashMap<>();
    DEFAULT_ROLES.forEach((name, perms) -> {
      UUID id = Ids.newId();
      jdbc.update("INSERT INTO roles (id, tenant_id, name, description, system_role) VALUES (?, ?, ?, ?, TRUE)",
          id, tenantId, name, "Built-in role");
      perms.forEach(p -> jdbc.update("INSERT INTO role_permissions (role_id, permission_code) VALUES (?, ?)", id, p));
      ids.put(name, id);
    });
    return ids;
  }

  @Transactional
  public void addMembership(UUID tenantId, UUID userId, UUID departmentId, List<UUID> roleIds) {
    jdbc.update("INSERT INTO tenant_memberships (tenant_id, user_id, department_id, status) VALUES (?, ?, ?, 'ACTIVE') "
        + "ON CONFLICT (tenant_id, user_id) DO UPDATE SET status = 'ACTIVE', department_id = EXCLUDED.department_id",
        tenantId, userId, departmentId);
    for (UUID r : roleIds) {
      jdbc.update("INSERT INTO membership_roles (tenant_id, user_id, role_id) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
          tenantId, userId, r);
    }
  }

  @Transactional(readOnly = true)
  public List<TenantView> listTenants() {
    CurrentUser u = Security.current();
    if (u.platformAdmin()) {
      return tenants.findAll().stream().map(DirectoryService::view).toList();
    }
    return jdbc.query("SELECT t.id, t.name, t.slug, t.status, t.storage_quota_bytes, t.created_at FROM tenants t "
            + "JOIN tenant_memberships m ON m.tenant_id = t.id WHERE m.user_id = ? ORDER BY t.name",
        (rs, i) -> new TenantView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
            (Long) rs.getObject(5), rs.getTimestamp(6).toInstant()), u.userId());
  }

  @Transactional(readOnly = true)
  public TenantView getTenant(UUID id) {
    CurrentUser u = Security.current();
    if (!u.platformAdmin() && !id.equals(u.tenantId())) {
      throw ApiException.notFound("Tenant");
    }
    return tenants.findById(id).map(DirectoryService::view).orElseThrow(() -> ApiException.notFound("Tenant"));
  }

  @Transactional
  public TenantView updateTenant(UUID id, String name, String status, Long quota) {
    CurrentUser u = Security.current();
    boolean ownAdmin = id.equals(u.tenantId()) && u.isTenantAdmin();
    if (!u.platformAdmin() && !ownAdmin) {
      throw ApiException.forbidden("Not allowed to update tenant");
    }
    Tenant t = tenants.findById(id).orElseThrow(() -> ApiException.notFound("Tenant"));
    if (name != null) {
      t.setName(name);
    }
    if (status != null) {
      if (!u.platformAdmin()) {
        throw ApiException.forbidden("Only platform administrators can change tenant status");
      }
      if (!List.of("ACTIVE", "SUSPENDED", "DECOMMISSIONED").contains(status)) {
        throw ApiException.badRequest("INVALID_STATUS", "Unknown tenant status");
      }
      t.setStatus(status);
    }
    if (quota != null) {
      if (!u.platformAdmin()) {
        throw ApiException.forbidden("Only platform administrators can change quotas");
      }
      t.setStorageQuotaBytes(quota <= 0 ? null : quota);
    }
    return view(t);
  }

  private static TenantView view(Tenant t) {
    return new TenantView(t.getId(), t.getName(), t.getSlug(), t.getStatus(), t.getStorageQuotaBytes(), t.getCreatedAt());
  }

  // ---------------------------------------------------------------- users

  @Transactional(readOnly = true)
  public List<UserView> listUsers(String q) {
    UUID tenantId = Security.current().requireTenant();
    String like = q == null || q.isBlank() ? null : "%" + q.toLowerCase() + "%";
    List<UserView> base = jdbc.query(
        "SELECT u.id, u.username, u.display_name, u.email, u.status, m.status AS mstatus, m.department_id, d.name AS dname, "
            + "u.created_at, u.last_login_at FROM tenant_memberships m JOIN users u ON u.id = m.user_id "
            + "LEFT JOIN departments d ON d.id = m.department_id WHERE m.tenant_id = ? "
            + "AND (?::text IS NULL OR lower(u.username) LIKE ? OR lower(u.display_name) LIKE ? OR lower(coalesce(u.email,'')) LIKE ?) "
            + "ORDER BY u.display_name LIMIT 500",
        (rs, i) -> new UserView(rs.getObject("id", UUID.class), rs.getString("username"), rs.getString("display_name"),
            rs.getString("email"), rs.getString("status"), rs.getString("mstatus"), rs.getObject("department_id", UUID.class),
            rs.getString("dname"), new ArrayList<>(), rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("last_login_at") == null ? null : rs.getTimestamp("last_login_at").toInstant()),
        tenantId, like, like, like, like);
    Map<UUID, List<RoleRef>> roles = new java.util.HashMap<>();
    jdbc.query("SELECT mr.user_id, r.id, r.name FROM membership_roles mr JOIN roles r ON r.id = mr.role_id WHERE mr.tenant_id = ?",
        rs -> {
          roles.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>())
              .add(new RoleRef(rs.getObject(2, UUID.class), rs.getString(3)));
        }, tenantId);
    base.forEach(v -> v.roles().addAll(roles.getOrDefault(v.id(), List.of())));
    return base;
  }

  @Transactional
  public UserView createUser(String username, String displayName, String email, String password,
                             UUID departmentId, List<UUID> roleIds) {
    CurrentUser u = Security.current();
    u.requirePermission("USER_MANAGE");
    UUID tenantId = u.requireTenant();
    User user = users.findByUsernameIgnoreCase(username).orElse(null);
    if (user == null) {
      user = new User(Ids.newId(), username, email, displayName == null ? username : displayName);
      if (password != null && !password.isBlank()) {
        if (password.length() < 8) {
          throw ApiException.badRequest("WEAK_PASSWORD", "Password must be at least 8 characters");
        }
        user.setPasswordHash(encoder.encode(password));
      }
      users.saveAndFlush(user);
    }
    validateRoles(tenantId, roleIds);
    addMembership(tenantId, user.getId(), departmentId, roleIds == null ? List.of() : roleIds);
    audit.record("USER_ADDED", "USER", user.getId(), null, Map.of("username", username));
    UUID id = user.getId();
    return listUsers(null).stream().filter(v -> v.id().equals(id)).findFirst().orElseThrow();
  }

  @Transactional
  public UserView updateMembership(UUID userId, UUID departmentId, boolean clearDepartment, List<UUID> roleIds,
                                   String membershipStatus, String displayName) {
    CurrentUser u = Security.current();
    u.requirePermission("USER_MANAGE");
    UUID tenantId = u.requireTenant();
    int exists = jdbc.queryForObject("SELECT count(*) FROM tenant_memberships WHERE tenant_id = ? AND user_id = ?",
        Integer.class, tenantId, userId);
    if (exists == 0) {
      throw ApiException.notFound("User");
    }
    if (departmentId != null || clearDepartment) {
      jdbc.update("UPDATE tenant_memberships SET department_id = ? WHERE tenant_id = ? AND user_id = ?",
          clearDepartment ? null : departmentId, tenantId, userId);
    }
    if (membershipStatus != null) {
      if (userId.equals(u.userId())) {
        throw ApiException.badRequest("SELF_SUSPEND", "You cannot change your own membership status");
      }
      jdbc.update("UPDATE tenant_memberships SET status = ? WHERE tenant_id = ? AND user_id = ?",
          membershipStatus, tenantId, userId);
    }
    if (roleIds != null) {
      validateRoles(tenantId, roleIds);
      jdbc.update("DELETE FROM membership_roles WHERE tenant_id = ? AND user_id = ?", tenantId, userId);
      roleIds.forEach(r -> jdbc.update("INSERT INTO membership_roles (tenant_id, user_id, role_id) VALUES (?, ?, ?)",
          tenantId, userId, r));
    }
    if (displayName != null && !displayName.isBlank()) {
      users.findById(userId).ifPresent(x -> x.setDisplayName(displayName));
    }
    audit.record("USER_UPDATED", "USER", userId, null, Map.of());
    return listUsers(null).stream().filter(v -> v.id().equals(userId)).findFirst().orElseThrow();
  }

  private void validateRoles(UUID tenantId, List<UUID> roleIds) {
    if (roleIds == null) {
      return;
    }
    for (UUID r : roleIds) {
      Integer n = jdbc.queryForObject("SELECT count(*) FROM roles WHERE id = ? AND tenant_id = ?", Integer.class, r, tenantId);
      if (n == null || n == 0) {
        throw ApiException.badRequest("INVALID_ROLE", "Unknown role " + r);
      }
    }
  }

  // ---------------------------------------------------------------- departments

  @Transactional(readOnly = true)
  public List<DepartmentView> listDepartments() {
    UUID tenantId = Security.current().requireTenant();
    return jdbc.query("SELECT d.id, d.parent_id, d.name, (SELECT count(*) FROM tenant_memberships m "
            + "WHERE m.tenant_id = d.tenant_id AND m.department_id = d.id) AS members FROM departments d "
            + "WHERE d.tenant_id = ? ORDER BY d.name",
        (rs, i) -> new DepartmentView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
            rs.getLong(4)), tenantId);
  }

  @Transactional
  public DepartmentView createDepartment(String name, UUID parentId) {
    CurrentUser u = Security.current();
    u.requirePermission("USER_MANAGE");
    UUID id = Ids.newId();
    jdbc.update("INSERT INTO departments (id, tenant_id, parent_id, name) VALUES (?, ?, ?, ?)",
        id, u.requireTenant(), parentId, name);
    audit.record("DEPARTMENT_CREATED", "DEPARTMENT", id, null, Map.of("name", name));
    return new DepartmentView(id, parentId, name, 0);
  }

  @Transactional
  public void renameDepartment(UUID id, String name) {
    CurrentUser u = Security.current();
    u.requirePermission("USER_MANAGE");
    if (jdbc.update("UPDATE departments SET name = ? WHERE id = ? AND tenant_id = ?", name, id, u.requireTenant()) == 0) {
      throw ApiException.notFound("Department");
    }
  }

  @Transactional
  public void deleteDepartment(UUID id) {
    CurrentUser u = Security.current();
    u.requirePermission("USER_MANAGE");
    UUID tenantId = u.requireTenant();
    Integer used = jdbc.queryForObject(
        "SELECT (SELECT count(*) FROM tenant_memberships WHERE tenant_id = ? AND department_id = ?) + "
            + "(SELECT count(*) FROM departments WHERE tenant_id = ? AND parent_id = ?) + "
            + "(SELECT count(*) FROM documents WHERE tenant_id = ? AND department_id = ?) + "
            + "(SELECT count(*) FROM folders WHERE tenant_id = ? AND department_id = ?)",
        Integer.class, tenantId, id, tenantId, id, tenantId, id, tenantId, id);
    if (used != null && used > 0) {
      throw ApiException.conflict("DEPARTMENT_IN_USE", "Department still has members, children or content");
    }
    jdbc.update("DELETE FROM acl_entries WHERE tenant_id = ? AND principal_type = 'DEPARTMENT' AND principal_id = ?", tenantId, id);
    if (jdbc.update("DELETE FROM departments WHERE id = ? AND tenant_id = ?", id, tenantId) == 0) {
      throw ApiException.notFound("Department");
    }
  }

  // ---------------------------------------------------------------- roles

  @Transactional(readOnly = true)
  public List<PermissionView> listPermissions() {
    return jdbc.query("SELECT code, description FROM permissions ORDER BY code",
        (rs, i) -> new PermissionView(rs.getString(1), rs.getString(2)));
  }

  @Transactional(readOnly = true)
  public List<RoleView> listRoles() {
    UUID tenantId = Security.current().requireTenant();
    Map<UUID, List<String>> perms = new java.util.HashMap<>();
    jdbc.query("SELECT rp.role_id, rp.permission_code FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
        + "WHERE r.tenant_id = ?", rs -> {
          perms.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>()).add(rs.getString(2));
        }, tenantId);
    return jdbc.query("SELECT r.id, r.name, r.description, r.system_role, "
            + "(SELECT count(*) FROM membership_roles mr WHERE mr.role_id = r.id) FROM roles r WHERE r.tenant_id = ? ORDER BY r.name",
        (rs, i) -> new RoleView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getBoolean(4),
            perms.getOrDefault(rs.getObject(1, UUID.class), List.of()), rs.getLong(5)), tenantId);
  }

  @Transactional
  public RoleView saveRole(UUID id, String name, String description, List<String> permissions) {
    CurrentUser u = Security.current();
    u.requirePermission("USER_MANAGE");
    UUID tenantId = u.requireTenant();
    if (permissions.contains("TENANT_ADMIN") && !u.isTenantAdmin()) {
      throw ApiException.forbidden("Only tenant administrators can grant TENANT_ADMIN");
    }
    UUID roleId = id;
    if (roleId == null) {
      roleId = Ids.newId();
      jdbc.update("INSERT INTO roles (id, tenant_id, name, description) VALUES (?, ?, ?, ?)", roleId, tenantId, name, description);
    } else {
      int n = jdbc.update("UPDATE roles SET name = ?, description = ? WHERE id = ? AND tenant_id = ?",
          name, description, roleId, tenantId);
      if (n == 0) {
        throw ApiException.notFound("Role");
      }
      jdbc.update("DELETE FROM role_permissions WHERE role_id = ?", roleId);
    }
    for (String p : permissions) {
      Integer known = jdbc.queryForObject("SELECT count(*) FROM permissions WHERE code = ?", Integer.class, p);
      if (known == null || known == 0) {
        throw ApiException.badRequest("INVALID_PERMISSION", "Unknown permission " + p);
      }
      jdbc.update("INSERT INTO role_permissions (role_id, permission_code) VALUES (?, ?)", roleId, p);
    }
    audit.record(id == null ? "ROLE_CREATED" : "ROLE_UPDATED", "ROLE", roleId, null, Map.of("name", name));
    UUID rid = roleId;
    return listRoles().stream().filter(r -> r.id().equals(rid)).findFirst().orElseThrow();
  }

  @Transactional
  public void deleteRole(UUID id) {
    CurrentUser u = Security.current();
    u.requirePermission("USER_MANAGE");
    UUID tenantId = u.requireTenant();
    Boolean system = jdbc.query("SELECT system_role FROM roles WHERE id = ? AND tenant_id = ?",
        rs -> rs.next() ? rs.getBoolean(1) : null, id, tenantId);
    if (system == null) {
      throw ApiException.notFound("Role");
    }
    if (system) {
      throw ApiException.conflict("SYSTEM_ROLE", "Built-in roles cannot be deleted");
    }
    jdbc.update("DELETE FROM acl_entries WHERE tenant_id = ? AND principal_type = 'ROLE' AND principal_id = ?", tenantId, id);
    jdbc.update("DELETE FROM roles WHERE id = ? AND tenant_id = ?", id, tenantId);
    audit.record("ROLE_DELETED", "ROLE", id, null, Map.of());
  }
}

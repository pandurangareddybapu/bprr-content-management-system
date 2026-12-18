package com.bprr.ecm.common.security;

import com.bprr.ecm.common.api.ApiException;
import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.common.tenant.TenantContext;
import com.bprr.ecm.common.util.Ids;
import com.bprr.ecm.platform.domain.Tenant;
import com.bprr.ecm.platform.domain.User;
import com.bprr.ecm.platform.infrastructure.TenantRepository;
import com.bprr.ecm.platform.infrastructure.UserRepository;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Implements steps 1-3 of the authorization decision: validated token ->
 * active user -> active tenant with membership -> role permissions.
 */
@Component
public class PrincipalResolver {

  private final UserRepository users;
  private final TenantRepository tenants;
  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final EcmProperties props;

  public PrincipalResolver(UserRepository users, TenantRepository tenants, JdbcTemplate jdbc,
                           TransactionTemplate tx, EcmProperties props) {
    this.users = users;
    this.tenants = tenants;
    this.jdbc = jdbc;
    this.tx = tx;
    this.props = props;
  }

  public CurrentUser resolve(Jwt jwt, String requestedTenant) {
    return TenantContext.callAsSystem(() -> tx.execute(status -> {
      User user = findOrProvision(jwt);
      if (!user.isActive()) {
        throw ApiException.forbidden("User account is disabled");
      }
      UUID tenantId = selectTenant(user, requestedTenant);
      if (tenantId == null) {
        return new CurrentUser(user.getId(), user.getUsername(), user.getDisplayName(), user.getEmail(),
            user.isPlatformAdmin(), null, null, Set.of(), Set.of());
      }
      Tenant tenant = tenants.findById(tenantId).orElseThrow(() -> ApiException.forbidden("Unknown tenant"));
      if (!tenant.isActive()) {
        throw ApiException.forbidden("Tenant is not active");
      }
      List<java.util.Map<String, Object>> rows = jdbc.queryForList(
          "SELECT department_id, status FROM tenant_memberships WHERE tenant_id = ? AND user_id = ?",
          tenantId, user.getId());
      if (rows.isEmpty() || !"ACTIVE".equals(rows.get(0).get("status"))) {
        if (user.isPlatformAdmin()) {
          // Break-glass platform administration of a tenant without membership.
          return new CurrentUser(user.getId(), user.getUsername(), user.getDisplayName(), user.getEmail(),
              true, tenantId, null, Set.of(), Set.of(CurrentUser.TENANT_ADMIN));
        }
        throw ApiException.forbidden("Not a member of the selected tenant");
      }
      UUID departmentId = (UUID) rows.get(0).get("department_id");
      Set<UUID> roleIds = new HashSet<>(jdbc.queryForList(
          "SELECT role_id FROM membership_roles WHERE tenant_id = ? AND user_id = ?", UUID.class, tenantId, user.getId()));
      Set<String> perms = new HashSet<>(jdbc.queryForList(
          "SELECT DISTINCT rp.permission_code FROM membership_roles mr JOIN role_permissions rp ON rp.role_id = mr.role_id "
              + "WHERE mr.tenant_id = ? AND mr.user_id = ?", String.class, tenantId, user.getId()));
      if (user.isPlatformAdmin()) {
        perms.add(CurrentUser.TENANT_ADMIN);
      }
      return new CurrentUser(user.getId(), user.getUsername(), user.getDisplayName(), user.getEmail(),
          user.isPlatformAdmin(), tenantId, departmentId, Set.copyOf(roleIds), Set.copyOf(perms));
    }));
  }

  private UUID selectTenant(User user, String requested) {
    if (requested != null && !requested.isBlank()) {
      try {
        return UUID.fromString(requested.trim());
      } catch (IllegalArgumentException e) {
        return tenants.findBySlug(requested.trim()).map(Tenant::getId)
            .orElseThrow(() -> ApiException.badRequest("INVALID_TENANT", "Unknown tenant " + requested));
      }
    }
    List<UUID> memberships = jdbc.queryForList(
        "SELECT m.tenant_id FROM tenant_memberships m JOIN tenants t ON t.id = m.tenant_id "
            + "WHERE m.user_id = ? AND m.status = 'ACTIVE' AND t.status = 'ACTIVE' ORDER BY m.created_at LIMIT 1",
        UUID.class, user.getId());
    return memberships.isEmpty() ? null : memberships.get(0);
  }

  private User findOrProvision(Jwt jwt) {
    String subject = jwt.getSubject();
    if (!props.getSecurity().isOidc()) {
      UUID id;
      try {
        id = UUID.fromString(subject);
      } catch (IllegalArgumentException e) {
        throw ApiException.unauthorized("Invalid token subject");
      }
      return users.findById(id).orElseThrow(() -> ApiException.unauthorized("Unknown user"));
    }
    Optional<User> existing = users.findByExternalId(subject);
    if (existing.isPresent()) {
      return existing.get();
    }
    String username = Optional.ofNullable(jwt.getClaimAsString("preferred_username")).orElse(subject);
    Optional<User> byName = users.findByUsernameIgnoreCase(username);
    if (byName.isPresent() && byName.get().getExternalId() == null) {
      User linked = byName.get();
      linked.setExternalId(subject);
      return linked;
    }
    if (!props.getSecurity().isJitProvisioning()) {
      throw ApiException.forbidden("User is not provisioned");
    }
    String name = Optional.ofNullable(jwt.getClaimAsString("name")).orElse(username);
    User created = new User(Ids.newId(), byName.isPresent() ? subject : username, jwt.getClaimAsString("email"), name);
    created.setExternalId(subject);
    created.setLastLoginAt(Instant.now());
    users.save(created);
    // Auto-join the default tenant as a reader so federated users can sign in immediately.
    tenants.findBySlug(props.getSecurity().getDefaultTenantSlug()).ifPresent(t -> {
      jdbc.update("INSERT INTO tenant_memberships (tenant_id, user_id, status) VALUES (?, ?, 'ACTIVE') ON CONFLICT DO NOTHING",
          t.getId(), created.getId());
      jdbc.update("INSERT INTO membership_roles (tenant_id, user_id, role_id) "
          + "SELECT ?, ?, id FROM roles WHERE tenant_id = ? AND name = 'Contributor' ON CONFLICT DO NOTHING",
          t.getId(), created.getId(), t.getId());
    });
    return created;
  }
}

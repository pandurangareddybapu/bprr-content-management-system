package com.bprr.ecm.common.security;

import com.bprr.ecm.common.api.ApiException;
import java.util.Set;
import java.util.UUID;

/**
 * The authenticated principal resolved for the current request: identity,
 * selected tenant, department, roles and effective tenant permissions.
 */
public record CurrentUser(
    UUID userId,
    String username,
    String displayName,
    String email,
    boolean platformAdmin,
    UUID tenantId,
    UUID departmentId,
    Set<UUID> roleIds,
    Set<String> permissions) {

  public static final String TENANT_ADMIN = "TENANT_ADMIN";

  public boolean hasTenant() {
    return tenantId != null;
  }

  public UUID requireTenant() {
    if (tenantId == null) {
      throw ApiException.badRequest("TENANT_REQUIRED", "No tenant selected; send the X-Tenant-ID header");
    }
    return tenantId;
  }

  public boolean isTenantAdmin() {
    return permissions.contains(TENANT_ADMIN);
  }

  public boolean hasPermission(String permission) {
    return permissions.contains(TENANT_ADMIN) || permissions.contains(permission);
  }

  public void requirePermission(String permission) {
    if (!hasPermission(permission)) {
      throw ApiException.forbidden("Missing permission " + permission);
    }
  }
}

package com.bprr.ecm.platform.api;

import com.bprr.ecm.platform.application.DirectoryService;
import com.bprr.ecm.platform.application.DirectoryService.DepartmentView;
import com.bprr.ecm.platform.application.DirectoryService.MeView;
import com.bprr.ecm.platform.application.DirectoryService.PermissionView;
import com.bprr.ecm.platform.application.DirectoryService.RoleView;
import com.bprr.ecm.platform.application.DirectoryService.TenantView;
import com.bprr.ecm.platform.application.DirectoryService.UserView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Tenants, users, departments, roles and permissions. */
@RestController
@RequestMapping("/api/v1")
public class DirectoryController {

  public record CreateTenantRequest(@NotBlank @Size(max = 200) String name, @NotBlank String slug,
                                    Long storageQuotaBytes, UUID adminUserId) {}
  public record UpdateTenantRequest(String name, String status, Long storageQuotaBytes) {}
  public record CreateUserRequest(@NotBlank @Size(max = 150) String username, String displayName, String email,
                                  String password, UUID departmentId, List<UUID> roleIds) {}
  public record UpdateUserRequest(UUID departmentId, Boolean clearDepartment, List<UUID> roleIds, String status,
                                  String displayName) {}
  public record DepartmentRequest(@NotBlank @Size(max = 200) String name, UUID parentId) {}
  public record RoleRequest(@NotBlank @Size(max = 100) String name, String description, @NotNull List<String> permissions) {}

  private final DirectoryService directory;

  public DirectoryController(DirectoryService directory) {
    this.directory = directory;
  }

  @GetMapping("/users/me")
  public MeView me() {
    return directory.me();
  }

  @PostMapping("/tenants")
  @ResponseStatus(HttpStatus.CREATED)
  public TenantView createTenant(@Valid @RequestBody CreateTenantRequest r) {
    return directory.createTenant(r.name(), r.slug(), r.storageQuotaBytes(), r.adminUserId());
  }

  @GetMapping("/tenants")
  public List<TenantView> tenants() {
    return directory.listTenants();
  }

  @GetMapping("/tenants/{id}")
  public TenantView tenant(@PathVariable UUID id) {
    return directory.getTenant(id);
  }

  @PatchMapping("/tenants/{id}")
  public TenantView updateTenant(@PathVariable UUID id, @RequestBody UpdateTenantRequest r) {
    return directory.updateTenant(id, r.name(), r.status(), r.storageQuotaBytes());
  }

  @GetMapping("/users")
  public List<UserView> users(@RequestParam(required = false) String q) {
    return directory.listUsers(q);
  }

  @PostMapping("/users")
  @ResponseStatus(HttpStatus.CREATED)
  public UserView createUser(@Valid @RequestBody CreateUserRequest r) {
    return directory.createUser(r.username(), r.displayName(), r.email(), r.password(), r.departmentId(), r.roleIds());
  }

  @PatchMapping("/users/{id}")
  public UserView updateUser(@PathVariable UUID id, @RequestBody UpdateUserRequest r) {
    return directory.updateMembership(id, r.departmentId(), Boolean.TRUE.equals(r.clearDepartment()), r.roleIds(),
        r.status(), r.displayName());
  }

  @GetMapping("/departments")
  public List<DepartmentView> departments() {
    return directory.listDepartments();
  }

  @PostMapping("/departments")
  @ResponseStatus(HttpStatus.CREATED)
  public DepartmentView createDepartment(@Valid @RequestBody DepartmentRequest r) {
    return directory.createDepartment(r.name(), r.parentId());
  }

  @PatchMapping("/departments/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void renameDepartment(@PathVariable UUID id, @Valid @RequestBody DepartmentRequest r) {
    directory.renameDepartment(id, r.name());
  }

  @DeleteMapping("/departments/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteDepartment(@PathVariable UUID id) {
    directory.deleteDepartment(id);
  }

  @GetMapping("/permissions")
  public List<PermissionView> permissions() {
    return directory.listPermissions();
  }

  @GetMapping("/roles")
  public List<RoleView> roles() {
    return directory.listRoles();
  }

  @PostMapping("/roles")
  @ResponseStatus(HttpStatus.CREATED)
  public RoleView createRole(@Valid @RequestBody RoleRequest r) {
    return directory.saveRole(null, r.name(), r.description(), r.permissions());
  }

  @PutMapping("/roles/{id}")
  public RoleView updateRole(@PathVariable UUID id, @Valid @RequestBody RoleRequest r) {
    return directory.saveRole(id, r.name(), r.description(), r.permissions());
  }

  @DeleteMapping("/roles/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteRole(@PathVariable UUID id) {
    directory.deleteRole(id);
  }
}

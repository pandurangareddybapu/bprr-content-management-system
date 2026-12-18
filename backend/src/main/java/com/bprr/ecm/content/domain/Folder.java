package com.bprr.ecm.content.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "folders")
public class Folder {
  @Id
  private UUID id;
  @Column(name = "tenant_id", nullable = false)
  private UUID tenantId;
  @Column(name = "parent_id")
  private UUID parentId;
  @Column(nullable = false)
  private String name;
  @Column(name = "owner_id", nullable = false)
  private UUID ownerId;
  @Column(name = "department_id")
  private UUID departmentId;
  @Column(name = "inherit_acl", nullable = false)
  private boolean inheritAcl = true;
  @JdbcTypeCode(SqlTypes.ARRAY)
  @Column(name = "acl_path", columnDefinition = "uuid[]", nullable = false)
  private UUID[] aclPath = new UUID[0];
  @JdbcTypeCode(SqlTypes.ARRAY)
  @Column(name = "ancestor_ids", columnDefinition = "uuid[]", nullable = false)
  private UUID[] ancestorIds = new UUID[0];
  @Version
  @Column(name = "row_version", nullable = false)
  private long rowVersion;
  @Column(name = "created_at", nullable = false)
  private Instant createdAt = Instant.now();
  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt = Instant.now();
  @Column(name = "deleted_at")
  private Instant deletedAt;

  protected Folder() {}

  public Folder(UUID id, UUID tenantId, Folder parent, String name, UUID ownerId, UUID departmentId) {
    this.id = id;
    this.tenantId = tenantId;
    this.name = name;
    this.ownerId = ownerId;
    this.departmentId = departmentId;
    placeUnder(parent);
  }

  /** Recomputes this folder's inherited ACL path and ancestor chain under a new parent. */
  public void placeUnder(Folder parent) {
    this.parentId = parent == null ? null : parent.getId();
    if (parent == null) {
      this.ancestorIds = new UUID[0];
      this.aclPath = new UUID[] {id};
    } else {
      this.ancestorIds = append(parent.getAncestorIds(), parent.getId());
      this.aclPath = inheritAcl ? append(parent.getAclPath(), id) : new UUID[] {id};
    }
    touch();
  }

  public void setInheritAcl(boolean inherit, Folder parent) {
    this.inheritAcl = inherit;
    placeUnder(parent);
  }

  static UUID[] append(UUID[] base, UUID id) {
    UUID[] out = java.util.Arrays.copyOf(base, base.length + 1);
    out[base.length] = id;
    return out;
  }

  public void touch() { this.updatedAt = Instant.now(); }
  public boolean isDeleted() { return deletedAt != null; }
  public UUID getId() { return id; }
  public UUID getTenantId() { return tenantId; }
  public UUID getParentId() { return parentId; }
  public String getName() { return name; }
  public void setName(String name) { this.name = name; touch(); }
  public UUID getOwnerId() { return ownerId; }
  public UUID getDepartmentId() { return departmentId; }
  public void setDepartmentId(UUID departmentId) { this.departmentId = departmentId; touch(); }
  public boolean isInheritAcl() { return inheritAcl; }
  public UUID[] getAclPath() { return aclPath; }
  public UUID[] getAncestorIds() { return ancestorIds; }
  public long getRowVersion() { return rowVersion; }
  public Instant getCreatedAt() { return createdAt; }
  public Instant getUpdatedAt() { return updatedAt; }
  public Instant getDeletedAt() { return deletedAt; }
  public void setDeletedAt(Instant deletedAt) { this.deletedAt = deletedAt; touch(); }
}

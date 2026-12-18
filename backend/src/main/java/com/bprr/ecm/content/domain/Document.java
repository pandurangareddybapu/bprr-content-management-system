package com.bprr.ecm.content.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "documents")
public class Document {
  @Id
  private UUID id;
  @Column(name = "tenant_id", nullable = false)
  private UUID tenantId;
  @Column(name = "folder_id")
  private UUID folderId;
  @Column(nullable = false)
  private String name;
  private String description;
  @Column(name = "mime_type")
  private String mimeType;
  @Enumerated(EnumType.STRING)
  @Column(name = "content_category", nullable = false)
  private ContentCategory contentCategory = ContentCategory.DOCUMENT;
  @Column(name = "current_version_id")
  private UUID currentVersionId;
  @Column(name = "current_version_no", nullable = false)
  private int currentVersionNo;
  @Column(name = "size_bytes", nullable = false)
  private long sizeBytes;
  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private DocumentStatus status;
  @Column(name = "owner_id", nullable = false)
  private UUID ownerId;
  @Column(name = "department_id")
  private UUID departmentId;
  @Column(name = "created_by", nullable = false)
  private UUID createdBy;
  @Column(name = "updated_by")
  private UUID updatedBy;
  @Column(name = "checked_out_by")
  private UUID checkedOutBy;
  @Column(name = "checked_out_at")
  private Instant checkedOutAt;
  @Column(name = "inherit_acl", nullable = false)
  private boolean inheritAcl = true;
  @JdbcTypeCode(SqlTypes.ARRAY)
  @Column(name = "acl_path", columnDefinition = "uuid[]", nullable = false)
  private UUID[] aclPath = new UUID[0];
  @Column(name = "retention_policy_id")
  private UUID retentionPolicyId;
  @Column(name = "retain_until")
  private Instant retainUntil;
  @Column(name = "legal_hold_count", nullable = false)
  private int legalHoldCount;
  @Version
  @Column(name = "row_version", nullable = false)
  private long rowVersion;
  @Column(name = "created_at", nullable = false)
  private Instant createdAt = Instant.now();
  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt = Instant.now();
  @Column(name = "deleted_at")
  private Instant deletedAt;
  @Column(name = "purged_at")
  private Instant purgedAt;

  protected Document() {}

  public Document(UUID id, UUID tenantId, Folder folder, String name, String mimeType, UUID ownerId, UUID departmentId) {
    this.id = id;
    this.tenantId = tenantId;
    this.name = name;
    this.mimeType = mimeType;
    this.contentCategory = ContentCategory.fromMime(mimeType);
    this.ownerId = ownerId;
    this.createdBy = ownerId;
    this.departmentId = departmentId;
    this.status = DocumentStatus.PROCESSING;
    placeIn(folder);
  }

  public void placeIn(Folder folder) {
    this.folderId = folder == null ? null : folder.getId();
    this.aclPath = inheritAcl && folder != null ? Folder.append(folder.getAclPath(), id) : new UUID[] {id};
    touch();
  }

  public void setInheritAcl(boolean inherit, Folder folder) {
    this.inheritAcl = inherit;
    placeIn(folder);
  }

  public boolean isDeleted() { return deletedAt != null; }
  public boolean isOnLegalHold() { return legalHoldCount > 0; }
  public boolean isUnderRetention() { return retainUntil != null && retainUntil.isAfter(Instant.now()); }
  public boolean isCheckedOut() { return checkedOutBy != null; }
  public void touch() { this.updatedAt = Instant.now(); }

  public UUID getId() { return id; }
  public UUID getTenantId() { return tenantId; }
  public UUID getFolderId() { return folderId; }
  public String getName() { return name; }
  public void setName(String name) { this.name = name; touch(); }
  public String getDescription() { return description; }
  public void setDescription(String description) { this.description = description; touch(); }
  public String getMimeType() { return mimeType; }
  public void setMimeType(String mimeType) {
    this.mimeType = mimeType;
    this.contentCategory = ContentCategory.fromMime(mimeType);
  }
  public ContentCategory getContentCategory() { return contentCategory; }
  public UUID getCurrentVersionId() { return currentVersionId; }
  public int getCurrentVersionNo() { return currentVersionNo; }
  public void setCurrentVersion(DocumentVersion v) {
    this.currentVersionId = v.getId();
    this.currentVersionNo = v.getVersionNumber();
    this.sizeBytes = v.getSizeBytes();
    if (v.getMimeType() != null) {
      setMimeType(v.getMimeType());
    }
    touch();
  }
  public long getSizeBytes() { return sizeBytes; }
  public DocumentStatus getStatus() { return status; }
  public void setStatus(DocumentStatus status) { this.status = status; touch(); }
  public UUID getOwnerId() { return ownerId; }
  public void setOwnerId(UUID ownerId) { this.ownerId = ownerId; }
  public UUID getDepartmentId() { return departmentId; }
  public void setDepartmentId(UUID departmentId) { this.departmentId = departmentId; touch(); }
  public UUID getCreatedBy() { return createdBy; }
  public UUID getUpdatedBy() { return updatedBy; }
  public void setUpdatedBy(UUID updatedBy) { this.updatedBy = updatedBy; }
  public UUID getCheckedOutBy() { return checkedOutBy; }
  public Instant getCheckedOutAt() { return checkedOutAt; }
  public void checkOut(UUID userId) { this.checkedOutBy = userId; this.checkedOutAt = userId == null ? null : Instant.now(); }
  public boolean isInheritAcl() { return inheritAcl; }
  public UUID[] getAclPath() { return aclPath; }
  public UUID getRetentionPolicyId() { return retentionPolicyId; }
  public Instant getRetainUntil() { return retainUntil; }
  public void applyRetention(UUID policyId, Instant until) { this.retentionPolicyId = policyId; this.retainUntil = until; }
  public int getLegalHoldCount() { return legalHoldCount; }
  public long getRowVersion() { return rowVersion; }
  public Instant getCreatedAt() { return createdAt; }
  public Instant getUpdatedAt() { return updatedAt; }
  public Instant getDeletedAt() { return deletedAt; }
  public void setDeletedAt(Instant deletedAt) { this.deletedAt = deletedAt; touch(); }
  public Instant getPurgedAt() { return purgedAt; }
  public void markPurged() { this.purgedAt = Instant.now(); this.status = DocumentStatus.DELETED; touch(); }
  public boolean isPurged() { return purgedAt != null; }
  public String etag() { return "\"" + id + "-" + rowVersion + "\""; }
}

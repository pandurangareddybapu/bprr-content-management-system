package com.bprr.ecm.upload.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "upload_sessions")
public class UploadSession {
  @Id
  private UUID id;
  @Column(name = "tenant_id", nullable = false)
  private UUID tenantId;
  @Column(name = "document_id", nullable = false)
  private UUID documentId;
  @Column(name = "new_document", nullable = false)
  private boolean newDocument;
  @Column(name = "folder_id")
  private UUID folderId;
  @Column(name = "file_name", nullable = false)
  private String fileName;
  @Column(name = "mime_type", nullable = false)
  private String mimeType;
  @Column(name = "declared_size", nullable = false)
  private long declaredSize;
  @Column(name = "declared_checksum")
  private String declaredChecksum;
  @Column(name = "part_size", nullable = false)
  private long partSize;
  @Column(name = "part_count", nullable = false)
  private int partCount;
  @Column(nullable = false)
  private String strategy;
  @Column(nullable = false)
  private String status;
  @Column(name = "storage_provider", nullable = false)
  private String storageProvider;
  @Column(nullable = false)
  private String bucket;
  @Column(name = "staging_key", nullable = false)
  private String stagingKey;
  @Column(name = "provider_upload_id")
  private String providerUploadId;
  @Column(name = "version_comment")
  private String versionComment;
  @Column(nullable = false)
  private boolean checkin;
  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "metadata_json", columnDefinition = "jsonb")
  private Map<String, Object> metadataJson;
  @Column(name = "created_by", nullable = false)
  private UUID createdBy;
  @Column(name = "created_at", nullable = false)
  private Instant createdAt = Instant.now();
  @Column(name = "expires_at", nullable = false)
  private Instant expiresAt;
  @Column(name = "completed_at")
  private Instant completedAt;

  protected UploadSession() {}

  public UploadSession(UUID id, UUID tenantId, UUID documentId, boolean newDocument, UUID folderId, String fileName,
                       String mimeType, long declaredSize, String declaredChecksum, long partSize, int partCount,
                       String strategy, String storageProvider, String bucket, String stagingKey, UUID createdBy,
                       Instant expiresAt) {
    this.id = id;
    this.tenantId = tenantId;
    this.documentId = documentId;
    this.newDocument = newDocument;
    this.folderId = folderId;
    this.fileName = fileName;
    this.mimeType = mimeType;
    this.declaredSize = declaredSize;
    this.declaredChecksum = declaredChecksum;
    this.partSize = partSize;
    this.partCount = partCount;
    this.strategy = strategy;
    this.status = "INITIATED";
    this.storageProvider = storageProvider;
    this.bucket = bucket;
    this.stagingKey = stagingKey;
    this.createdBy = createdBy;
    this.expiresAt = expiresAt;
  }

  public boolean isOpen() {
    return ("INITIATED".equals(status) || "UPLOADING".equals(status)) && expiresAt.isAfter(Instant.now());
  }

  public UUID getId() { return id; }
  public UUID getTenantId() { return tenantId; }
  public UUID getDocumentId() { return documentId; }
  public boolean isNewDocument() { return newDocument; }
  public UUID getFolderId() { return folderId; }
  public String getFileName() { return fileName; }
  public String getMimeType() { return mimeType; }
  public long getDeclaredSize() { return declaredSize; }
  public String getDeclaredChecksum() { return declaredChecksum; }
  public long getPartSize() { return partSize; }
  public int getPartCount() { return partCount; }
  public String getStrategy() { return strategy; }
  public String getStatus() { return status; }
  public void setStatus(String status) { this.status = status; }
  public String getStorageProvider() { return storageProvider; }
  public String getBucket() { return bucket; }
  public String getStagingKey() { return stagingKey; }
  public String getProviderUploadId() { return providerUploadId; }
  public void setProviderUploadId(String providerUploadId) { this.providerUploadId = providerUploadId; }
  public String getVersionComment() { return versionComment; }
  public void setVersionComment(String versionComment) { this.versionComment = versionComment; }
  public boolean isCheckin() { return checkin; }
  public void setCheckin(boolean checkin) { this.checkin = checkin; }
  public Map<String, Object> getMetadataJson() { return metadataJson; }
  public void setMetadataJson(Map<String, Object> metadataJson) { this.metadataJson = metadataJson; }
  public UUID getCreatedBy() { return createdBy; }
  public Instant getCreatedAt() { return createdAt; }
  public Instant getExpiresAt() { return expiresAt; }
  public Instant getCompletedAt() { return completedAt; }
  public void setCompletedAt(Instant completedAt) { this.completedAt = completedAt; }
}

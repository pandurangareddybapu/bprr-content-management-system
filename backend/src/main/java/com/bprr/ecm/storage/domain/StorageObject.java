package com.bprr.ecm.storage.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "storage_objects")
public class StorageObject {
  public static final String STAGING = "STAGING";
  public static final String QUARANTINED = "QUARANTINED";
  public static final String ACTIVE = "ACTIVE";
  public static final String REJECTED = "REJECTED";
  public static final String DELETED = "DELETED";

  @Id
  private UUID id;
  @Column(name = "tenant_id", nullable = false)
  private UUID tenantId;
  @Column(name = "storage_provider", nullable = false)
  private String storageProvider;
  @Column(nullable = false)
  private String bucket;
  @Column(name = "object_key", nullable = false)
  private String objectKey;
  @Column(name = "checksum_sha256")
  private String checksumSha256;
  @Column(name = "file_size", nullable = false)
  private long fileSize;
  @Column(name = "content_type")
  private String contentType;
  private String encryption;
  @Column(nullable = false)
  private String state;
  @Column(name = "created_at", nullable = false)
  private Instant createdAt = Instant.now();
  @Column(name = "deleted_at")
  private Instant deletedAt;

  protected StorageObject() {}

  public StorageObject(UUID id, UUID tenantId, String provider, String bucket, String key, long size,
                       String contentType, String state) {
    this.id = id;
    this.tenantId = tenantId;
    this.storageProvider = provider;
    this.bucket = bucket;
    this.objectKey = key;
    this.fileSize = size;
    this.contentType = contentType;
    this.state = state;
    this.encryption = "SSE-PROVIDER";
  }

  public UUID getId() { return id; }
  public UUID getTenantId() { return tenantId; }
  public String getStorageProvider() { return storageProvider; }
  public String getBucket() { return bucket; }
  public void setBucket(String bucket) { this.bucket = bucket; }
  public String getObjectKey() { return objectKey; }
  public void setObjectKey(String objectKey) { this.objectKey = objectKey; }
  public String getChecksumSha256() { return checksumSha256; }
  public void setChecksumSha256(String checksumSha256) { this.checksumSha256 = checksumSha256; }
  public long getFileSize() { return fileSize; }
  public String getContentType() { return contentType; }
  public String getState() { return state; }
  public void setState(String state) { this.state = state; }
  public Instant getCreatedAt() { return createdAt; }
  public Instant getDeletedAt() { return deletedAt; }
  public void setDeletedAt(Instant deletedAt) { this.deletedAt = deletedAt; }
}

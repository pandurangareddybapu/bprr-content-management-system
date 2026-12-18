package com.bprr.ecm.content.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Immutable version: points at a version-specific object that is never overwritten. */
@Entity
@Table(name = "document_versions")
public class DocumentVersion {
  @Id
  private UUID id;
  @Column(name = "tenant_id", nullable = false)
  private UUID tenantId;
  @Column(name = "document_id", nullable = false)
  private UUID documentId;
  @Column(name = "version_number", nullable = false)
  private int versionNumber;
  @Column(name = "storage_object_id", nullable = false)
  private UUID storageObjectId;
  @Column(name = "checksum_sha256")
  private String checksumSha256;
  @Column(name = "size_bytes", nullable = false)
  private long sizeBytes;
  @Column(name = "mime_type")
  private String mimeType;
  @Column(name = "original_filename", nullable = false)
  private String originalFilename;
  private String comment;
  @Column(name = "processing_status", nullable = false)
  private String processingStatus = "PENDING";
  @Column(name = "restored_from_id")
  private UUID restoredFromId;
  @Column(name = "created_by", nullable = false)
  private UUID createdBy;
  @Column(name = "created_at", nullable = false)
  private Instant createdAt = Instant.now();

  protected DocumentVersion() {}

  public DocumentVersion(UUID id, UUID tenantId, UUID documentId, int versionNumber, UUID storageObjectId,
                         long sizeBytes, String mimeType, String originalFilename, String comment, UUID createdBy) {
    this.id = id;
    this.tenantId = tenantId;
    this.documentId = documentId;
    this.versionNumber = versionNumber;
    this.storageObjectId = storageObjectId;
    this.sizeBytes = sizeBytes;
    this.mimeType = mimeType;
    this.originalFilename = originalFilename;
    this.comment = comment;
    this.createdBy = createdBy;
  }

  public UUID getId() { return id; }
  public UUID getTenantId() { return tenantId; }
  public UUID getDocumentId() { return documentId; }
  public int getVersionNumber() { return versionNumber; }
  public UUID getStorageObjectId() { return storageObjectId; }
  public String getChecksumSha256() { return checksumSha256; }
  public void setChecksumSha256(String checksumSha256) { this.checksumSha256 = checksumSha256; }
  public long getSizeBytes() { return sizeBytes; }
  public String getMimeType() { return mimeType; }
  public void setMimeType(String mimeType) { this.mimeType = mimeType; }
  public String getOriginalFilename() { return originalFilename; }
  public String getComment() { return comment; }
  public String getProcessingStatus() { return processingStatus; }
  public void setProcessingStatus(String processingStatus) { this.processingStatus = processingStatus; }
  public UUID getRestoredFromId() { return restoredFromId; }
  public void setRestoredFromId(UUID restoredFromId) { this.restoredFromId = restoredFromId; }
  public UUID getCreatedBy() { return createdBy; }
  public Instant getCreatedAt() { return createdAt; }
}

package com.bprr.ecm.platform.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "tenants")
public class Tenant {
  @Id
  private UUID id;
  @Column(nullable = false)
  private String name;
  @Column(nullable = false, unique = true)
  private String slug;
  @Column(nullable = false)
  private String status = "ACTIVE";
  @Column(name = "storage_quota_bytes")
  private Long storageQuotaBytes;
  @JdbcTypeCode(SqlTypes.JSON)
  @Column(columnDefinition = "jsonb")
  private Map<String, Object> settings = new HashMap<>();
  @Column(name = "created_at", nullable = false)
  private Instant createdAt = Instant.now();
  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt = Instant.now();

  protected Tenant() {}

  public Tenant(UUID id, String name, String slug, Long quota) {
    this.id = id;
    this.name = name;
    this.slug = slug;
    this.storageQuotaBytes = quota;
  }

  public boolean isActive() { return "ACTIVE".equals(status); }
  public UUID getId() { return id; }
  public String getName() { return name; }
  public void setName(String name) { this.name = name; touch(); }
  public String getSlug() { return slug; }
  public String getStatus() { return status; }
  public void setStatus(String status) { this.status = status; touch(); }
  public Long getStorageQuotaBytes() { return storageQuotaBytes; }
  public void setStorageQuotaBytes(Long q) { this.storageQuotaBytes = q; touch(); }
  public Map<String, Object> getSettings() { return settings; }
  public void setSettings(Map<String, Object> settings) { this.settings = settings; touch(); }
  public Instant getCreatedAt() { return createdAt; }
  public Instant getUpdatedAt() { return updatedAt; }
  private void touch() { this.updatedAt = Instant.now(); }
}

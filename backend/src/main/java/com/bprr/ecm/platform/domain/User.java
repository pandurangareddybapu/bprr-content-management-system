package com.bprr.ecm.platform.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "users")
public class User {
  @Id
  private UUID id;
  @Column(nullable = false)
  private String username;
  private String email;
  @Column(name = "display_name", nullable = false)
  private String displayName;
  @Column(name = "password_hash")
  private String passwordHash;
  @Column(name = "external_id")
  private String externalId;
  @Column(nullable = false)
  private String status = "ACTIVE";
  @Column(name = "platform_admin", nullable = false)
  private boolean platformAdmin;
  @Column(name = "created_at", nullable = false)
  private Instant createdAt = Instant.now();
  @Column(name = "last_login_at")
  private Instant lastLoginAt;

  protected User() {}

  public User(UUID id, String username, String email, String displayName) {
    this.id = id;
    this.username = username;
    this.email = email;
    this.displayName = displayName;
  }

  public boolean isActive() { return "ACTIVE".equals(status); }
  public UUID getId() { return id; }
  public String getUsername() { return username; }
  public String getEmail() { return email; }
  public void setEmail(String email) { this.email = email; }
  public String getDisplayName() { return displayName; }
  public void setDisplayName(String displayName) { this.displayName = displayName; }
  public String getPasswordHash() { return passwordHash; }
  public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
  public String getExternalId() { return externalId; }
  public void setExternalId(String externalId) { this.externalId = externalId; }
  public String getStatus() { return status; }
  public void setStatus(String status) { this.status = status; }
  public boolean isPlatformAdmin() { return platformAdmin; }
  public void setPlatformAdmin(boolean platformAdmin) { this.platformAdmin = platformAdmin; }
  public Instant getCreatedAt() { return createdAt; }
  public Instant getLastLoginAt() { return lastLoginAt; }
  public void setLastLoginAt(Instant lastLoginAt) { this.lastLoginAt = lastLoginAt; }
}

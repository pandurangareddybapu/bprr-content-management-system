package com.bprr.ecm.sharing.application;

import com.bprr.ecm.access.application.AccessService;
import com.bprr.ecm.access.domain.Permission;
import com.bprr.ecm.audit.application.AuditService;
import com.bprr.ecm.common.api.ApiException;
import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.common.security.CurrentUser;
import com.bprr.ecm.common.security.Security;
import com.bprr.ecm.common.tenant.TenantContext;
import com.bprr.ecm.common.util.Hashing;
import com.bprr.ecm.common.util.Ids;
import com.bprr.ecm.content.application.ContentViews.AccessUrl;
import com.bprr.ecm.content.application.DocumentService;
import com.bprr.ecm.content.domain.Document;
import com.bprr.ecm.content.domain.DocumentStatus;
import com.bprr.ecm.content.domain.DocumentVersion;
import com.bprr.ecm.content.infrastructure.DocumentRepository;
import com.bprr.ecm.content.infrastructure.DocumentVersionRepository;
import com.bprr.ecm.events.OutboxService;
import com.bprr.ecm.events.Topics;
import com.bprr.ecm.notification.application.NotificationService;
import com.bprr.ecm.storage.application.StorageService;
import com.bprr.ecm.storage.domain.StorageObject;
import com.bprr.ecm.storage.infrastructure.StorageObjectRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Internal (user) and external (link) sharing. Link tokens are random 256-bit
 * bearer secrets returned once; only their SHA-256 hash is stored.
 */
@Service
public class ShareService {

  public record CreateShare(String type, UUID userId, String permission, Instant expiresAt, String password,
                            Boolean allowDownload, Integer maxDownloads) {}
  public record ShareView(UUID id, UUID documentId, String type, UUID sharedWithUserId, String sharedWithName,
                          String permission, boolean passwordProtected, boolean allowDownload, Integer maxDownloads,
                          int downloadCount, Instant expiresAt, UUID createdBy, String createdByName, Instant createdAt,
                          Instant revokedAt, String url) {}
  public record PublicShareView(String documentName, String mimeType, long sizeBytes, Instant expiresAt,
                                boolean passwordRequired, boolean allowDownload, boolean previewAvailable) {}

  private final JdbcTemplate jdbc;
  private final DocumentService documents;
  private final DocumentRepository documentRepo;
  private final DocumentVersionRepository versions;
  private final StorageObjectRepository objects;
  private final StorageService storage;
  private final AccessService access;
  private final AuditService audit;
  private final OutboxService outbox;
  private final NotificationService notifications;
  private final PasswordEncoder encoder;
  private final EcmProperties props;
  private final TransactionTemplate tx;

  public ShareService(JdbcTemplate jdbc, DocumentService documents, DocumentRepository documentRepo,
                      DocumentVersionRepository versions, StorageObjectRepository objects, StorageService storage,
                      AccessService access, AuditService audit, OutboxService outbox,
                      NotificationService notifications, PasswordEncoder encoder, EcmProperties props,
                      TransactionTemplate tx) {
    this.jdbc = jdbc;
    this.documents = documents;
    this.documentRepo = documentRepo;
    this.versions = versions;
    this.objects = objects;
    this.storage = storage;
    this.access = access;
    this.audit = audit;
    this.outbox = outbox;
    this.notifications = notifications;
    this.encoder = encoder;
    this.props = props;
    this.tx = tx;
  }

  @Transactional
  public ShareView create(UUID documentId, CreateShare c) {
    CurrentUser u = Security.current();
    Document d = documents.load(documentId, false);
    access.requireDocument(u, d, Permission.MANAGE, "DOCUMENT_SHARE");
    if (d.getStatus() == DocumentStatus.QUARANTINED || d.getCurrentVersionId() == null) {
      throw ApiException.conflict("NOT_SHAREABLE", "Document is not available for sharing");
    }
    String type = c.type() == null ? "USER" : c.type().toUpperCase();
    String permission = c.permission() == null ? "READ" : c.permission().toUpperCase();
    if (!List.of("READ", "WRITE").contains(permission)) {
      throw ApiException.badRequest("INVALID_PERMISSION", "Share permission must be READ or WRITE");
    }
    if (c.expiresAt() != null && c.expiresAt().isBefore(Instant.now())) {
      throw ApiException.badRequest("INVALID_EXPIRY", "Expiry must be in the future");
    }
    UUID id = Ids.newId();
    String token = null;
    if ("USER".equals(type)) {
      if (c.userId() == null) {
        throw ApiException.badRequest("USER_REQUIRED", "userId is required for user shares");
      }
      Integer member = jdbc.queryForObject("SELECT count(*) FROM tenant_memberships WHERE tenant_id = ? AND user_id = ? "
          + "AND status = 'ACTIVE'", Integer.class, d.getTenantId(), c.userId());
      if (member == null || member == 0) {
        throw ApiException.badRequest("INVALID_USER", "User is not an active member of this tenant");
      }
      jdbc.update("UPDATE document_shares SET revoked_at = NOW() WHERE tenant_id = ? AND document_id = ? "
          + "AND share_type = 'USER' AND shared_with_user_id = ? AND revoked_at IS NULL", d.getTenantId(), documentId, c.userId());
      jdbc.update("INSERT INTO document_shares (id, tenant_id, document_id, share_type, shared_with_user_id, permission, "
              + "expires_at, created_by) VALUES (?, ?, ?, 'USER', ?, ?, ?, ?)",
          id, d.getTenantId(), documentId, c.userId(), permission, ts(c.expiresAt()), u.userId());
      notifications.notify(d.getTenantId(), c.userId(), "DOCUMENT_SHARED", u.displayName() + " shared a document with you",
          d.getName() + " (" + permission.toLowerCase() + " access)", "/documents/" + documentId);
    } else if ("LINK".equals(type)) {
      u.requirePermission("DOCUMENT_SHARE_EXTERNAL");
      if (!"READ".equals(permission)) {
        throw ApiException.badRequest("INVALID_PERMISSION", "External links are read-only");
      }
      Instant expires = c.expiresAt() != null ? c.expiresAt() : Instant.now().plusSeconds(7 * 24 * 3600);
      if (expires.isAfter(Instant.now().plusSeconds(90L * 24 * 3600))) {
        throw ApiException.badRequest("INVALID_EXPIRY", "External links may be valid for at most 90 days");
      }
      token = Hashing.randomToken(32);
      jdbc.update("INSERT INTO document_shares (id, tenant_id, document_id, share_type, token_hash, permission, "
              + "password_hash, allow_download, max_downloads, expires_at, created_by) VALUES (?, ?, ?, 'LINK', ?, 'READ', ?, ?, ?, ?, ?)",
          id, d.getTenantId(), documentId, Hashing.sha256Hex(token),
          c.password() == null || c.password().isBlank() ? null : encoder.encode(c.password()),
          c.allowDownload() == null || c.allowDownload(), c.maxDownloads(), ts(expires), u.userId());
    } else {
      throw ApiException.badRequest("INVALID_TYPE", "Share type must be USER or LINK");
    }
    audit.record("DOCUMENT_SHARED", "DOCUMENT", documentId, documentId,
        Map.of("shareId", id.toString(), "type", type, "permission", permission,
            "userId", String.valueOf(c.userId())));
    outbox.publish(Topics.DOCUMENT_UPDATED, d.getTenantId(), documentId, null, Map.of("reason", "share"));
    ShareView view = list(documentId).stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
    if (token != null) {
      view = withUrl(view, props.getWebBaseUrl() + "/s/" + token);
    }
    return view;
  }

  @Transactional(readOnly = true)
  public List<ShareView> list(UUID documentId) {
    CurrentUser u = Security.current();
    Document d = documents.load(documentId, false);
    access.requireDocument(u, d, Permission.MANAGE, "DOCUMENT_SHARES_READ");
    return jdbc.query("SELECT s.*, su.display_name AS swn, cu.display_name AS cbn FROM document_shares s "
            + "LEFT JOIN users su ON su.id = s.shared_with_user_id JOIN users cu ON cu.id = s.created_by "
            + "WHERE s.tenant_id = ? AND s.document_id = ? ORDER BY s.created_at DESC",
        (rs, i) -> new ShareView(rs.getObject("id", UUID.class), documentId, rs.getString("share_type"),
            rs.getObject("shared_with_user_id", UUID.class), rs.getString("swn"), rs.getString("permission"),
            rs.getString("password_hash") != null, rs.getBoolean("allow_download"), (Integer) rs.getObject("max_downloads"),
            rs.getInt("download_count"), instant(rs.getTimestamp("expires_at")), rs.getObject("created_by", UUID.class),
            rs.getString("cbn"), rs.getTimestamp("created_at").toInstant(), instant(rs.getTimestamp("revoked_at")), null),
        d.getTenantId(), documentId);
  }

  @Transactional
  public void revoke(UUID shareId) {
    CurrentUser u = Security.current();
    Map<String, Object> row = jdbc.query("SELECT document_id, created_by FROM document_shares WHERE id = ? AND tenant_id = ?",
        rs -> rs.next() ? Map.<String, Object>of("doc", rs.getObject(1), "by", rs.getObject(2)) : null,
        shareId, u.requireTenant());
    if (row == null) {
      throw ApiException.notFound("Share");
    }
    UUID documentId = (UUID) row.get("doc");
    Document d = documents.load(documentId, true);
    if (!u.userId().equals(row.get("by"))) {
      access.requireDocument(u, d, Permission.MANAGE, "SHARE_REVOKE");
    }
    jdbc.update("UPDATE document_shares SET revoked_at = NOW() WHERE id = ? AND revoked_at IS NULL", shareId);
    audit.record("SHARE_REVOKED", "DOCUMENT", documentId, documentId, Map.of("shareId", shareId.toString()));
    outbox.publish(Topics.DOCUMENT_UPDATED, d.getTenantId(), documentId, null, Map.of("reason", "share"));
  }

  // ------------------------------------------------------------------ public (anonymous) access

  private record LinkShare(UUID id, UUID tenantId, UUID documentId, String passwordHash, boolean allowDownload,
                           Integer maxDownloads, int downloadCount, Instant expiresAt) {}

  private LinkShare resolve(String token) {
    if (token == null || token.length() < 20 || token.length() > 100) {
      throw ApiException.notFound("Share");
    }
    String hash = Hashing.sha256Hex(token);
    LinkShare s = TenantContext.callAsSystem(() -> tx.execute(st -> jdbc.query(
        "SELECT id, tenant_id, document_id, password_hash, allow_download, max_downloads, download_count, expires_at "
            + "FROM document_shares WHERE token_hash = ? AND share_type = 'LINK' AND revoked_at IS NULL",
        rs -> rs.next() ? new LinkShare(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
            rs.getString(4), rs.getBoolean(5), (Integer) rs.getObject(6), rs.getInt(7), instant(rs.getTimestamp(8))) : null,
        hash)));
    if (s == null || (s.expiresAt() != null && s.expiresAt().isBefore(Instant.now()))) {
      throw ApiException.notFound("Share");
    }
    return s;
  }

  public PublicShareView describe(String token) {
    LinkShare s = resolve(token);
    return TenantContext.callAs(s.tenantId(), () -> tx.execute(st -> {
      Document d = liveDocument(s);
      DocumentVersion v = versions.findById(d.getCurrentVersionId()).orElseThrow(() -> ApiException.notFound("Share"));
      boolean preview = v.getMimeType() != null && (v.getMimeType().startsWith("image/") || v.getMimeType().equals("application/pdf")
          || v.getMimeType().startsWith("video/") || v.getMimeType().startsWith("audio/"));
      return new PublicShareView(d.getName(), v.getMimeType(), v.getSizeBytes(), s.expiresAt(), s.passwordHash() != null,
          s.allowDownload(), preview);
    }));
  }

  public AccessUrl access(String token, String password, boolean download) {
    LinkShare s = resolve(token);
    if (s.passwordHash() != null && (password == null || !encoder.matches(password, s.passwordHash()))) {
      throw ApiException.unauthorized("Password required or incorrect");
    }
    if (download && !s.allowDownload()) {
      throw ApiException.forbidden("Downloads are disabled for this link");
    }
    return TenantContext.callAs(s.tenantId(), () -> tx.execute(st -> {
      if (download) {
        int updated = jdbc.update("UPDATE document_shares SET download_count = download_count + 1 WHERE id = ? "
            + "AND (max_downloads IS NULL OR download_count < max_downloads)", s.id());
        if (updated == 0) {
          throw ApiException.forbidden("Download limit reached");
        }
      }
      Document d = liveDocument(s);
      DocumentVersion v = versions.findById(d.getCurrentVersionId()).orElseThrow(() -> ApiException.notFound("Share"));
      StorageObject o = objects.findById(v.getStorageObjectId())
          .filter(x -> StorageObject.ACTIVE.equals(x.getState())).orElseThrow(() -> ApiException.notFound("Share"));
      audit.recordAnonymous(s.tenantId(), download ? "PUBLIC_LINK_DOWNLOAD" : "PUBLIC_LINK_VIEW", d.getId(),
          Map.of("shareId", s.id().toString()));
      String mime = v.getMimeType() == null ? "application/octet-stream" : v.getMimeType();
      boolean inline = !download && (mime.startsWith("image/") || mime.equals("application/pdf")
          || mime.startsWith("video/") || mime.startsWith("audio/"));
      return new AccessUrl(storage.downloadUrl(o, v.getOriginalFilename(), inline ? mime : "application/octet-stream",
          inline).toString(), storage.downloadExpiry(), v.getOriginalFilename(), mime, v.getSizeBytes(), "ORIGINAL");
    }));
  }

  private Document liveDocument(LinkShare s) {
    Document d = documentRepo.findById(s.documentId()).orElseThrow(() -> ApiException.notFound("Share"));
    if (d.isDeleted() || d.isPurged() || d.getCurrentVersionId() == null || d.getStatus() == DocumentStatus.QUARANTINED) {
      throw ApiException.notFound("Share");
    }
    return d;
  }

  private static ShareView withUrl(ShareView v, String url) {
    return new ShareView(v.id(), v.documentId(), v.type(), v.sharedWithUserId(), v.sharedWithName(), v.permission(),
        v.passwordProtected(), v.allowDownload(), v.maxDownloads(), v.downloadCount(), v.expiresAt(), v.createdBy(),
        v.createdByName(), v.createdAt(), v.revokedAt(), url);
  }

  private static Timestamp ts(Instant i) {
    return i == null ? null : Timestamp.from(i);
  }

  private static Instant instant(Timestamp t) {
    return t == null ? null : t.toInstant();
  }
}

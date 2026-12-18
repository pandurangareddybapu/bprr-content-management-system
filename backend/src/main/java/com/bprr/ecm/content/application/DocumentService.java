package com.bprr.ecm.content.application;

import com.bprr.ecm.access.application.AccessService;
import com.bprr.ecm.access.application.AclService;
import com.bprr.ecm.access.domain.Permission;
import com.bprr.ecm.audit.application.AuditService;
import com.bprr.ecm.common.api.ApiException;
import com.bprr.ecm.common.security.CurrentUser;
import com.bprr.ecm.common.security.Security;
import com.bprr.ecm.common.util.Ids;
import com.bprr.ecm.content.application.ContentViews.AccessUrl;
import com.bprr.ecm.content.application.ContentViews.CommentView;
import com.bprr.ecm.content.application.ContentViews.DocumentDetail;
import com.bprr.ecm.content.application.ContentViews.PathItem;
import com.bprr.ecm.content.application.ContentViews.VersionView;
import com.bprr.ecm.content.domain.Document;
import com.bprr.ecm.content.domain.DocumentStatus;
import com.bprr.ecm.content.domain.DocumentVersion;
import com.bprr.ecm.content.domain.Folder;
import com.bprr.ecm.content.infrastructure.DocumentRepository;
import com.bprr.ecm.content.infrastructure.DocumentVersionRepository;
import com.bprr.ecm.content.infrastructure.FolderRepository;
import com.bprr.ecm.events.OutboxService;
import com.bprr.ecm.events.Topics;
import com.bprr.ecm.storage.application.StorageService;
import com.bprr.ecm.storage.domain.StorageObject;
import com.bprr.ecm.storage.infrastructure.StorageObjectRepository;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Document use cases: details, metadata, lifecycle (check-out, trash, purge),
 * versions, controlled access URLs, comments and ACLs. Every path runs the
 * full authorization decision before touching storage.
 */
@Service
public class DocumentService {

  /** Types that may be rendered inline in a browser. HTML/SVG/XML are always downloaded. */
  private static final Set<String> INLINE_SAFE = Set.of(
      "application/pdf", "image/png", "image/jpeg", "image/gif", "image/webp", "image/bmp", "text/plain",
      "audio/mpeg", "audio/mp4", "audio/ogg", "audio/wav", "audio/x-wav", "audio/webm", "audio/flac",
      "video/mp4", "video/webm", "video/ogg", "video/quicktime");

  public record UpdateCommand(String name, String description, List<String> tags, UUID metadataSchemaId,
                              Map<String, Object> metadata, UUID departmentId) {}

  private final DocumentRepository documents;
  private final DocumentVersionRepository versions;
  private final FolderRepository folders;
  private final FolderService folderService;
  private final StorageObjectRepository objects;
  private final StorageService storage;
  private final AccessService access;
  private final AclService acl;
  private final MetadataService metadata;
  private final AuditService audit;
  private final OutboxService outbox;
  private final JdbcTemplate jdbc;

  public DocumentService(DocumentRepository documents, DocumentVersionRepository versions, FolderRepository folders,
                         FolderService folderService, StorageObjectRepository objects, StorageService storage,
                         AccessService access, AclService acl, MetadataService metadata, AuditService audit,
                         OutboxService outbox, JdbcTemplate jdbc) {
    this.documents = documents;
    this.versions = versions;
    this.folders = folders;
    this.folderService = folderService;
    this.objects = objects;
    this.storage = storage;
    this.access = access;
    this.acl = acl;
    this.metadata = metadata;
    this.audit = audit;
    this.outbox = outbox;
    this.jdbc = jdbc;
  }

  /** Loads a live document of the current tenant (404 otherwise). */
  public Document load(UUID id, boolean includeDeleted) {
    CurrentUser u = Security.current();
    Document d = documents.findById(id).orElseThrow(() -> ApiException.notFound("Document"));
    if (!d.getTenantId().equals(u.requireTenant()) || d.isPurged() || (!includeDeleted && d.isDeleted())) {
      throw ApiException.notFound("Document");
    }
    return d;
  }

  // ------------------------------------------------------------------ read

  @Transactional(readOnly = true)
  public DocumentDetail get(UUID id) {
    CurrentUser u = Security.current();
    Document d = load(id, true);
    Permission p = access.requireDocument(u, d, Permission.READ, "DOCUMENT_READ");
    if (d.isDeleted() && !p.includes(Permission.MANAGE)) {
      throw ApiException.notFound("Document");
    }
    return detail(d, p);
  }

  DocumentDetail detail(Document d, Permission p) {
    UUID tenantId = d.getTenantId();
    Folder folder = d.getFolderId() == null ? null : folders.findById(d.getFolderId()).orElse(null);
    List<PathItem> path = folderService.path(folder);
    VersionView current = d.getCurrentVersionId() == null ? null
        : versions.findById(d.getCurrentVersionId()).map(v -> versionView(v, d)).orElse(null);
    if (current == null) {
      // first version still in processing: expose the latest version for status display
      current = versions.findByDocumentIdOrderByVersionNumberDesc(d.getId()).stream().findFirst()
          .map(v -> versionView(v, d)).orElse(null);
    }
    MetadataService.DocumentMetadata md = metadata.metadata(tenantId, d.getId());
    String owner = name(d.getOwnerId());
    String checkedOutBy = d.getCheckedOutBy() == null ? null : name(d.getCheckedOutBy());
    String thumb = thumbnailUrl(d);
    String wf = jdbc.query("SELECT id FROM workflow_instances WHERE tenant_id = ? AND document_id = ? AND status = 'IN_PROGRESS'",
        rs -> rs.next() ? rs.getString(1) : null, tenantId, d.getId());
    return new DocumentDetail(d.getId(), d.getFolderId(), path, d.getName(), d.getDescription(), d.getMimeType(),
        d.getContentCategory().name(), d.getStatus().name(), d.getSizeBytes(), current, d.getOwnerId(), owner,
        d.getDepartmentId(), d.getCheckedOutBy(), checkedOutBy, d.getCheckedOutAt(), d.getRetentionPolicyId(),
        d.getRetainUntil(), d.isOnLegalHold(), md.schemaId(), md.values(), metadata.tags(tenantId, d.getId()),
        p.name(), d.isInheritAcl(), d.getCreatedAt(), d.getUpdatedAt(), d.getDeletedAt(), d.etag(), thumb, wf);
  }

  @Transactional(readOnly = true)
  public List<VersionView> versions(UUID id) {
    Document d = load(id, false);
    access.requireDocument(Security.current(), d, Permission.READ, "DOCUMENT_VERSIONS_READ");
    return versions.findByDocumentIdOrderByVersionNumberDesc(id).stream().map(v -> versionView(v, d)).toList();
  }

  private VersionView versionView(DocumentVersion v, Document d) {
    return new VersionView(v.getId(), v.getVersionNumber(), v.getSizeBytes(), v.getMimeType(), v.getOriginalFilename(),
        v.getChecksumSha256(), v.getComment(), v.getProcessingStatus(), v.getCreatedBy(), name(v.getCreatedBy()),
        v.getCreatedAt(), v.getRestoredFromId(), v.getId().equals(d.getCurrentVersionId()));
  }

  // ------------------------------------------------------------------ update

  @Transactional
  public DocumentDetail update(UUID id, String ifMatch, UpdateCommand cmd) {
    CurrentUser u = Security.current();
    Document d = load(id, false);
    Permission p = access.requireDocument(u, d, Permission.WRITE, "DOCUMENT_UPDATE");
    checkEtag(d, ifMatch);
    guardEditable(d, u, false);
    Map<String, Object> changes = new HashMap<>();
    if (cmd.name() != null && !cmd.name().equals(d.getName())) {
      FolderService.validateName(cmd.name());
      changes.put("name", Map.of("from", d.getName(), "to", cmd.name()));
      d.setName(cmd.name().trim());
    }
    if (cmd.description() != null) {
      d.setDescription(cmd.description().isBlank() ? null : cmd.description());
      changes.put("description", true);
    }
    if (cmd.departmentId() != null) {
      d.setDepartmentId(cmd.departmentId());
      changes.put("departmentId", cmd.departmentId().toString());
    }
    if (cmd.tags() != null) {
      metadata.setTags(d.getTenantId(), id, cmd.tags());
      changes.put("tags", cmd.tags());
    }
    if (cmd.metadata() != null || cmd.metadataSchemaId() != null) {
      MetadataService.DocumentMetadata existing = metadata.metadata(d.getTenantId(), id);
      UUID schema = cmd.metadataSchemaId() != null ? cmd.metadataSchemaId() : existing.schemaId();
      Map<String, Object> values = metadata.validate(d.getTenantId(), schema,
          cmd.metadata() != null ? cmd.metadata() : existing.values());
      metadata.saveDocumentMetadata(d.getTenantId(), id, schema, values);
      changes.put("metadata", true);
    }
    d.setUpdatedBy(u.userId());
    d.touch();
    documents.flush();
    audit.record("DOCUMENT_UPDATED", "DOCUMENT", id, id, changes);
    outbox.publish(Topics.DOCUMENT_UPDATED, d.getTenantId(), id, d.getCurrentVersionId(), Map.of("reason", "metadata"));
    return detail(d, p);
  }

  @Transactional
  public DocumentDetail move(UUID id, UUID targetFolderId) {
    CurrentUser u = Security.current();
    Document d = load(id, false);
    Permission p = access.requireDocument(u, d, Permission.WRITE, "DOCUMENT_MOVE");
    guardEditable(d, u, false);
    Folder target = null;
    if (targetFolderId != null) {
      target = folderService.load(targetFolderId);
      access.requireFolder(u, target, Permission.WRITE, "DOCUMENT_MOVE");
    } else {
      u.requirePermission("DOCUMENT_CREATE");
    }
    UUID from = d.getFolderId();
    d.placeIn(target);
    documents.flush();
    audit.record("DOCUMENT_MOVED", "DOCUMENT", id, id, Map.of("from", String.valueOf(from), "to", String.valueOf(targetFolderId)));
    outbox.publish(Topics.DOCUMENT_UPDATED, d.getTenantId(), id, d.getCurrentVersionId(), Map.of("reason", "move"));
    return detail(d, p);
  }

  // ------------------------------------------------------------------ lifecycle

  @Transactional
  public DocumentDetail checkOut(UUID id) {
    CurrentUser u = Security.current();
    Document d = load(id, false);
    Permission p = access.requireDocument(u, d, Permission.WRITE, "DOCUMENT_CHECKOUT");
    guardEditable(d, u, true);
    if (d.isCheckedOut()) {
      if (d.getCheckedOutBy().equals(u.userId())) {
        return detail(d, p);
      }
      throw ApiException.locked("CHECKED_OUT", "Document is checked out by another user");
    }
    d.checkOut(u.userId());
    documents.flush();
    audit.record("DOCUMENT_CHECKED_OUT", "DOCUMENT", id, id, Map.of());
    return detail(d, p);
  }

  @Transactional
  public DocumentDetail checkIn(UUID id) {
    CurrentUser u = Security.current();
    Document d = load(id, false);
    Permission p = access.requireDocument(u, d, Permission.WRITE, "DOCUMENT_CHECKIN");
    if (!d.isCheckedOut()) {
      return detail(d, p);
    }
    if (!d.getCheckedOutBy().equals(u.userId()) && !p.includes(Permission.MANAGE)) {
      throw ApiException.locked("CHECKED_OUT", "Only the lock holder or a manager can release the check-out");
    }
    d.checkOut(null);
    documents.flush();
    audit.record("DOCUMENT_CHECKED_IN", "DOCUMENT", id, id, Map.of());
    return detail(d, p);
  }

  @Transactional
  public void softDelete(UUID id) {
    CurrentUser u = Security.current();
    Document d = load(id, false);
    access.requireDocument(u, d, Permission.MANAGE, "DOCUMENT_DELETE");
    guardDeletable(d, u);
    d.setDeletedAt(Instant.now());
    audit.record("DOCUMENT_DELETED", "DOCUMENT", id, id, Map.of("name", d.getName()));
    outbox.publish(Topics.DOCUMENT_DELETED, d.getTenantId(), id, null, Map.of("soft", true));
  }

  @Transactional
  public DocumentDetail undelete(UUID id) {
    CurrentUser u = Security.current();
    Document d = load(id, true);
    Permission p = access.requireDocument(u, d, Permission.MANAGE, "DOCUMENT_RESTORE");
    if (!d.isDeleted()) {
      return detail(d, p);
    }
    if (d.getFolderId() != null && folders.findById(d.getFolderId()).map(Folder::isDeleted).orElse(true)) {
      d.placeIn(null);
    }
    d.setDeletedAt(null);
    documents.flush();
    audit.record("DOCUMENT_RESTORED", "DOCUMENT", id, id, Map.of());
    outbox.publish(Topics.DOCUMENT_UPDATED, d.getTenantId(), id, d.getCurrentVersionId(), Map.of("reason", "restore"));
    return detail(d, p);
  }

  /** Permanent disposal from the trash: binaries removed, tombstone kept for records/audit. */
  @Transactional
  public void purge(UUID id) {
    CurrentUser u = Security.current();
    Document d = load(id, true);
    access.requireDocument(u, d, Permission.MANAGE, "DOCUMENT_PURGE");
    if (!d.isDeleted()) {
      throw ApiException.conflict("NOT_IN_TRASH", "Move the document to the trash before purging it");
    }
    guardDeletable(d, u);
    purgeInternal(d, "user");
    audit.record("DOCUMENT_PURGED", "DOCUMENT", id, id, Map.of("name", d.getName()));
  }

  /** Shared disposal routine (also used by retention enforcement). */
  @Transactional
  public void purgeInternal(Document d, String reason) {
    UUID tenantId = d.getTenantId();
    List<UUID> objectIds = jdbc.queryForList(
        "SELECT storage_object_id FROM document_versions WHERE tenant_id = ? AND document_id = ? "
            + "UNION SELECT r.storage_object_id FROM document_renditions r JOIN document_versions v ON v.id = r.version_id "
            + "WHERE v.tenant_id = ? AND v.document_id = ?", UUID.class, tenantId, d.getId(), tenantId, d.getId());
    for (UUID oid : objectIds) {
      objects.findById(oid).ifPresent(o -> {
        if (!StorageObject.DELETED.equals(o.getState())) {
          Integer sharedRefs = jdbc.queryForObject("SELECT count(*) FROM document_versions WHERE storage_object_id = ? "
              + "AND document_id <> ?", Integer.class, oid, d.getId());
          if (sharedRefs == null || sharedRefs == 0) {
            storage.purge(o);
          }
        }
      });
    }
    jdbc.update("DELETE FROM document_text WHERE tenant_id = ? AND version_id IN "
        + "(SELECT id FROM document_versions WHERE document_id = ?)", tenantId, d.getId());
    jdbc.update("DELETE FROM search_documents WHERE tenant_id = ? AND document_id = ?", tenantId, d.getId());
    jdbc.update("UPDATE document_shares SET revoked_at = NOW() WHERE tenant_id = ? AND document_id = ? AND revoked_at IS NULL",
        tenantId, d.getId());
    if (d.getDeletedAt() == null) {
      d.setDeletedAt(Instant.now());
    }
    d.markPurged();
    outbox.publish(Topics.DOCUMENT_DELETED, tenantId, d.getId(), null, Map.of("soft", false, "reason", reason));
  }

  @Transactional
  public DocumentDetail restoreVersion(UUID id, UUID versionId, String comment) {
    CurrentUser u = Security.current();
    Document d = documents.findForUpdate(id).orElseThrow(() -> ApiException.notFound("Document"));
    if (!d.getTenantId().equals(u.requireTenant()) || d.isDeleted()) {
      throw ApiException.notFound("Document");
    }
    Permission p = access.requireDocument(u, d, Permission.WRITE, "DOCUMENT_VERSION_RESTORE");
    guardEditable(d, u, true);
    DocumentVersion source = versions.findById(versionId)
        .filter(v -> v.getDocumentId().equals(id)).orElseThrow(() -> ApiException.notFound("Version"));
    if (!"READY".equals(source.getProcessingStatus())) {
      throw ApiException.conflict("VERSION_NOT_READY", "Only fully processed versions can be restored");
    }
    int next = versions.maxVersion(id) + 1;
    DocumentVersion v = new DocumentVersion(Ids.newId(), d.getTenantId(), id, next, source.getStorageObjectId(),
        source.getSizeBytes(), source.getMimeType(), source.getOriginalFilename(),
        comment != null ? comment : "Restored from version " + source.getVersionNumber(), u.userId());
    v.setChecksumSha256(source.getChecksumSha256());
    v.setRestoredFromId(source.getId());
    v.setProcessingStatus("READY");
    versions.saveAndFlush(v);
    // Derivatives and extracted text are immutable per object: reuse them for the restored version.
    jdbc.update("INSERT INTO document_renditions (id, tenant_id, version_id, kind, storage_object_id, mime_type) "
        + "SELECT gen_random_uuid(), tenant_id, ?, kind, storage_object_id, mime_type FROM document_renditions WHERE version_id = ?",
        v.getId(), source.getId());
    jdbc.update("INSERT INTO document_text (version_id, tenant_id, source, content, language) "
        + "SELECT ?, tenant_id, source, content, language FROM document_text WHERE version_id = ?", v.getId(), source.getId());
    d.setCurrentVersion(v);
    d.setUpdatedBy(u.userId());
    documents.flush();
    audit.record("DOCUMENT_VERSION_RESTORED", "DOCUMENT", id, id,
        Map.of("restoredFrom", source.getVersionNumber(), "newVersion", next));
    outbox.publish(Topics.DOCUMENT_UPDATED, d.getTenantId(), id, v.getId(), Map.of("reason", "version-restore"));
    return detail(d, p);
  }

  // ------------------------------------------------------------------ access URLs

  @Transactional
  public AccessUrl download(UUID id, UUID versionId) {
    CurrentUser u = Security.current();
    Document d = load(id, false);
    access.requireDocument(u, d, Permission.READ, "DOCUMENT_DOWNLOAD");
    DocumentVersion v = resolveVersion(d, versionId);
    StorageObject o = activeObject(v);
    audit.record("DOCUMENT_DOWNLOADED", "DOCUMENT", id, id, Map.of("version", v.getVersionNumber()));
    String ct = v.getMimeType() == null ? "application/octet-stream" : v.getMimeType();
    return new AccessUrl(storage.downloadUrl(o, v.getOriginalFilename(), ct, false).toString(),
        storage.downloadExpiry(), v.getOriginalFilename(), ct, v.getSizeBytes(), "ORIGINAL");
  }

  /**
   * Inline preview: PDF rendition when available, otherwise the original if its type is
   * safe to render inline. Audio/video stream with HTTP Range support.
   */
  @Transactional
  public AccessUrl preview(UUID id, UUID versionId) {
    CurrentUser u = Security.current();
    Document d = load(id, false);
    access.requireDocument(u, d, Permission.READ, "DOCUMENT_PREVIEW");
    DocumentVersion v = resolveVersion(d, versionId);
    activeObject(v);
    for (String kind : List.of("PREVIEW", "TRANSCODED")) {
      AccessUrl r = rendition(v, kind);
      if (r != null) {
        audit.record("DOCUMENT_PREVIEWED", "DOCUMENT", id, id, Map.of("version", v.getVersionNumber(), "kind", kind));
        return r;
      }
    }
    String mime = v.getMimeType() == null ? "" : v.getMimeType().toLowerCase(Locale.ROOT);
    if (!INLINE_SAFE.contains(mime)) {
      throw ApiException.notFound("Preview");
    }
    StorageObject o = activeObject(v);
    audit.record("DOCUMENT_PREVIEWED", "DOCUMENT", id, id, Map.of("version", v.getVersionNumber(), "kind", "ORIGINAL"));
    return new AccessUrl(storage.downloadUrl(o, v.getOriginalFilename(), mime, true).toString(), storage.downloadExpiry(),
        v.getOriginalFilename(), mime, v.getSizeBytes(), "ORIGINAL");
  }

  @Transactional(readOnly = true)
  public AccessUrl thumbnail(UUID id) {
    CurrentUser u = Security.current();
    Document d = load(id, false);
    access.requireDocument(u, d, Permission.READ, "DOCUMENT_THUMBNAIL");
    if (d.getCurrentVersionId() == null) {
      throw ApiException.notFound("Thumbnail");
    }
    AccessUrl r = rendition(versions.findById(d.getCurrentVersionId()).orElseThrow(), "THUMBNAIL");
    if (r == null) {
      throw ApiException.notFound("Thumbnail");
    }
    return r;
  }

  @Transactional(readOnly = true)
  public String extractedText(UUID id) {
    Document d = load(id, false);
    access.requireDocument(Security.current(), d, Permission.READ, "DOCUMENT_TEXT_READ");
    if (d.getCurrentVersionId() == null) {
      return "";
    }
    return jdbc.query("SELECT content FROM document_text WHERE version_id = ?", rs -> rs.next() ? rs.getString(1) : "",
        d.getCurrentVersionId());
  }

  private AccessUrl rendition(DocumentVersion v, String kind) {
    return jdbc.query("SELECT r.storage_object_id, r.mime_type FROM document_renditions r WHERE r.version_id = ? AND r.kind = ?",
        rs -> {
          if (!rs.next()) {
            return null;
          }
          StorageObject o = objects.findById(rs.getObject(1, UUID.class)).orElse(null);
          if (o == null || !StorageObject.ACTIVE.equals(o.getState())) {
            return null;
          }
          String mime = rs.getString(2);
          String name = baseName(v.getOriginalFilename()) + "." + kind.toLowerCase(Locale.ROOT) + extensionFor(mime);
          return new AccessUrl(storage.downloadUrl(o, name, mime, true).toString(), storage.downloadExpiry(), name, mime,
              o.getFileSize(), kind);
        }, v.getId(), kind);
  }

  private String thumbnailUrl(Document d) {
    if (d.getCurrentVersionId() == null) {
      return null;
    }
    return versions.findById(d.getCurrentVersionId()).map(v -> rendition(v, "THUMBNAIL")).map(AccessUrl::url).orElse(null);
  }

  private DocumentVersion resolveVersion(Document d, UUID versionId) {
    UUID vid = versionId != null ? versionId : d.getCurrentVersionId();
    if (vid == null) {
      throw ApiException.conflict("NOT_READY", "The document is still being processed");
    }
    DocumentVersion v = versions.findById(vid).filter(x -> x.getDocumentId().equals(d.getId()))
        .orElseThrow(() -> ApiException.notFound("Version"));
    if ("INFECTED".equals(v.getProcessingStatus())) {
      throw ApiException.forbidden("This version failed security scanning and is quarantined");
    }
    return v;
  }

  private StorageObject activeObject(DocumentVersion v) {
    StorageObject o = objects.findById(v.getStorageObjectId()).orElseThrow(() -> ApiException.notFound("Content"));
    if (!StorageObject.ACTIVE.equals(o.getState())) {
      throw ApiException.conflict("NOT_READY", "Content is not available yet (state " + o.getState() + ")");
    }
    return o;
  }

  // ------------------------------------------------------------------ ACL & comments

  @Transactional(readOnly = true)
  public AclService.AclView getAcl(UUID id) {
    Document d = load(id, false);
    access.requireDocument(Security.current(), d, Permission.READ, "DOCUMENT_ACL_READ");
    return acl.view(d.getTenantId(), id, d.getAclPath(), d.isInheritAcl());
  }

  @Transactional
  public AclService.AclView setAcl(UUID id, boolean inheritAcl, List<AclService.AclEntryInput> entries) {
    CurrentUser u = Security.current();
    Document d = load(id, false);
    access.requireDocument(u, d, Permission.MANAGE, "DOCUMENT_ACL_UPDATE");
    acl.replace(d.getTenantId(), "DOCUMENT", id, entries, u.userId());
    if (d.isInheritAcl() != inheritAcl) {
      Folder f = d.getFolderId() == null ? null : folders.findById(d.getFolderId()).orElse(null);
      d.setInheritAcl(inheritAcl, f);
      documents.flush();
    }
    audit.record("DOCUMENT_ACL_UPDATED", "DOCUMENT", id, id, Map.of("inheritAcl", inheritAcl, "entries", entries.size()));
    outbox.publish(Topics.DOCUMENT_UPDATED, d.getTenantId(), id, d.getCurrentVersionId(), Map.of("reason", "acl"));
    return acl.view(d.getTenantId(), id, d.getAclPath(), d.isInheritAcl());
  }

  @Transactional(readOnly = true)
  public List<CommentView> comments(UUID id) {
    Document d = load(id, false);
    access.requireDocument(Security.current(), d, Permission.READ, "DOCUMENT_COMMENTS_READ");
    return jdbc.query("SELECT c.id, c.author_id, u.display_name, c.body, c.page, c.created_at FROM document_comments c "
            + "JOIN users u ON u.id = c.author_id WHERE c.tenant_id = ? AND c.document_id = ? ORDER BY c.created_at",
        (rs, i) -> new CommentView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
            rs.getString(4), (Integer) rs.getObject(5), rs.getTimestamp(6).toInstant()), d.getTenantId(), id);
  }

  @Transactional
  public CommentView addComment(UUID id, String body, Integer page) {
    CurrentUser u = Security.current();
    Document d = load(id, false);
    access.requireDocument(u, d, Permission.READ, "DOCUMENT_COMMENT");
    if (body == null || body.isBlank() || body.length() > 10_000) {
      throw ApiException.badRequest("INVALID_COMMENT", "Comment must be 1-10000 characters");
    }
    UUID cid = Ids.newId();
    jdbc.update("INSERT INTO document_comments (id, tenant_id, document_id, author_id, body, page) VALUES (?, ?, ?, ?, ?, ?)",
        cid, d.getTenantId(), id, u.userId(), body, page);
    audit.record("DOCUMENT_COMMENTED", "DOCUMENT", id, id, Map.of("commentId", cid.toString()));
    return new CommentView(cid, u.userId(), u.displayName(), body, page, Instant.now());
  }

  // ------------------------------------------------------------------ guards

  /** Lifecycle rules for modifying a document. */
  public void guardEditable(Document d, CurrentUser u, boolean contentChange) {
    if (d.getStatus() == DocumentStatus.ARCHIVED) {
      throw ApiException.locked("ARCHIVED", "Archived documents are read-only");
    }
    if (d.getStatus() == DocumentStatus.QUARANTINED) {
      throw ApiException.locked("QUARANTINED", "Quarantined documents cannot be modified");
    }
    if (d.isCheckedOut() && !d.getCheckedOutBy().equals(u.userId())) {
      throw ApiException.locked("CHECKED_OUT", "Document is checked out by another user");
    }
    if (contentChange) {
      if (d.isOnLegalHold()) {
        throw ApiException.locked("LEGAL_HOLD", "Document is under legal hold");
      }
      if (d.getStatus() == DocumentStatus.IN_REVIEW) {
        throw ApiException.locked("IN_REVIEW", "Document is in an active review workflow");
      }
    }
  }

  private void guardDeletable(Document d, CurrentUser u) {
    if (d.isOnLegalHold()) {
      throw ApiException.locked("LEGAL_HOLD", "Document is under legal hold and cannot be deleted");
    }
    if (d.isUnderRetention()) {
      throw ApiException.locked("RETENTION", "Document is retained until " + d.getRetainUntil());
    }
    if (d.isCheckedOut() && !d.getCheckedOutBy().equals(u.userId())) {
      throw ApiException.locked("CHECKED_OUT", "Document is checked out by another user");
    }
    if (d.getStatus() == DocumentStatus.IN_REVIEW) {
      throw ApiException.locked("IN_REVIEW", "Document is in an active review workflow");
    }
  }

  private void checkEtag(Document d, String ifMatch) {
    if (ifMatch != null && !ifMatch.isBlank() && !ifMatch.equals("*") && !ifMatch.equals(d.etag())) {
      throw ApiException.preconditionFailed("The document was modified; reload and retry (ETag mismatch)");
    }
  }

  private String name(UUID userId) {
    return jdbc.query("SELECT display_name FROM users WHERE id = ?", rs -> rs.next() ? rs.getString(1) : null, userId);
  }

  private static String baseName(String fileName) {
    int dot = fileName.lastIndexOf('.');
    return dot > 0 ? fileName.substring(0, dot) : fileName;
  }

  private static String extensionFor(String mime) {
    return switch (mime) {
      case "application/pdf" -> ".pdf";
      case "image/png" -> ".png";
      case "image/jpeg" -> ".jpg";
      case "video/mp4" -> ".mp4";
      case "audio/mpeg" -> ".mp3";
      case "text/plain" -> ".txt";
      default -> "";
    };
  }
}

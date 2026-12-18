package com.bprr.ecm.upload.application;

import com.bprr.ecm.access.application.AccessService;
import com.bprr.ecm.access.domain.Permission;
import com.bprr.ecm.audit.application.AuditService;
import com.bprr.ecm.common.api.ApiException;
import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.common.security.CurrentUser;
import com.bprr.ecm.common.security.Security;
import com.bprr.ecm.common.tenant.TenantContext;
import com.bprr.ecm.common.util.Ids;
import com.bprr.ecm.content.application.DocumentService;
import com.bprr.ecm.content.application.FolderService;
import com.bprr.ecm.content.application.MetadataService;
import com.bprr.ecm.content.domain.ContentCategory;
import com.bprr.ecm.content.domain.Document;
import com.bprr.ecm.content.domain.DocumentVersion;
import com.bprr.ecm.content.domain.Folder;
import com.bprr.ecm.content.infrastructure.DocumentRepository;
import com.bprr.ecm.content.infrastructure.DocumentVersionRepository;
import com.bprr.ecm.events.OutboxService;
import com.bprr.ecm.events.Topics;
import com.bprr.ecm.platform.domain.Tenant;
import com.bprr.ecm.platform.infrastructure.TenantRepository;
import com.bprr.ecm.storage.application.StoragePort;
import com.bprr.ecm.storage.application.StorageService;
import com.bprr.ecm.storage.domain.StorageObject;
import com.bprr.ecm.upload.domain.UploadSession;
import com.bprr.ecm.upload.domain.UploadSessionRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Upload orchestration (storage-service boundary). Clients transfer bytes
 * directly to object storage with short-lived part URLs; the backend only
 * authorizes, tracks and verifies.
 */
@Service
public class UploadService {
  private static final Logger log = LoggerFactory.getLogger(UploadService.class);
  private static final int MAX_PARTS = 10_000;
  private static final long MIN_PART = 5L * 1024 * 1024;

  public record InitiateCommand(UUID folderId, UUID documentId, String fileName, String mimeType, long sizeBytes,
                                String checksumSha256, String comment, boolean checkin, Map<String, Object> metadata,
                                List<String> tags) {}
  public record UploadView(UUID uploadId, UUID documentId, String uploadStrategy, long partSizeBytes, int partCount,
                           Instant expiresAt, String status, String fileName, long sizeBytes,
                           List<StoragePort.PartInfo> uploadedParts) {}
  public record PartUrl(int partNumber, String url, Instant expiresAt) {}
  public record CompleteResult(UUID uploadId, UUID documentId, UUID versionId, int versionNumber, String status) {}

  private final UploadSessionRepository sessions;
  private final DocumentRepository documents;
  private final DocumentVersionRepository versions;
  private final DocumentService documentService;
  private final FolderService folders;
  private final StorageService storage;
  private final AccessService access;
  private final MetadataService metadata;
  private final TenantRepository tenants;
  private final OutboxService outbox;
  private final AuditService audit;
  private final EcmProperties props;
  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;

  public UploadService(UploadSessionRepository sessions, DocumentRepository documents, DocumentVersionRepository versions,
                       DocumentService documentService, FolderService folders, StorageService storage,
                       AccessService access, MetadataService metadata, TenantRepository tenants, OutboxService outbox,
                       AuditService audit, EcmProperties props, JdbcTemplate jdbc, TransactionTemplate tx) {
    this.sessions = sessions;
    this.documents = documents;
    this.versions = versions;
    this.documentService = documentService;
    this.folders = folders;
    this.storage = storage;
    this.access = access;
    this.metadata = metadata;
    this.tenants = tenants;
    this.outbox = outbox;
    this.audit = audit;
    this.props = props;
    this.jdbc = jdbc;
    this.tx = tx;
  }

  @Transactional
  public UploadView initiate(InitiateCommand c) {
    CurrentUser u = Security.current();
    UUID tenantId = u.requireTenant();
    EcmProperties.Storage cfg = props.getStorage();
    if (c.fileName() == null || c.fileName().isBlank() || c.fileName().length() > 255
        || c.fileName().contains("/") || c.fileName().contains("\\")) {
      throw ApiException.badRequest("INVALID_NAME", "Invalid file name");
    }
    if (c.sizeBytes() <= 0 || c.sizeBytes() > cfg.getMaxFileSizeBytes()) {
      throw ApiException.badRequest("INVALID_SIZE", "File size must be between 1 byte and " + cfg.getMaxFileSizeBytes());
    }
    String mime = c.mimeType() == null || c.mimeType().isBlank() ? "application/octet-stream"
        : c.mimeType().toLowerCase(Locale.ROOT).split(";")[0].trim();
    if (cfg.getBlockedMimeTypes().contains(mime)) {
      throw ApiException.badRequest("BLOCKED_TYPE", "File type " + mime + " is not allowed");
    }
    if (c.checksumSha256() != null && !c.checksumSha256().matches("[0-9a-fA-F]{64}")) {
      throw ApiException.badRequest("INVALID_CHECKSUM", "checksumSha256 must be 64 hex characters");
    }
    checkQuota(tenantId, c.sizeBytes());

    UUID documentId;
    boolean newDocument;
    UUID folderId = c.folderId();
    if (c.documentId() != null) {
      Document d = documentService.load(c.documentId(), false);
      access.requireDocument(u, d, Permission.WRITE, "DOCUMENT_VERSION_UPLOAD");
      documentService.guardEditable(d, u, true);
      documentId = d.getId();
      newDocument = false;
      folderId = d.getFolderId();
    } else {
      if (folderId != null) {
        Folder f = folders.load(folderId);
        access.requireFolder(u, f, Permission.WRITE, "DOCUMENT_UPLOAD");
      } else {
        u.requirePermission("DOCUMENT_CREATE");
      }
      if (c.metadata() != null && !c.metadata().isEmpty()) {
        metadata.validate(tenantId, null, c.metadata());
      }
      documentId = Ids.newId();
      newDocument = true;
    }

    UUID uploadId = Ids.newId();
    boolean single = c.sizeBytes() <= cfg.getSinglePartThresholdBytes();
    long partSize = Math.max(cfg.getPartSizeBytes(), MIN_PART);
    while (!single && Math.ceilDiv(c.sizeBytes(), partSize) > MAX_PARTS) {
      partSize *= 2;
    }
    int partCount = single ? 1 : (int) Math.ceilDiv(c.sizeBytes(), partSize);
    String category = ContentCategory.fromMime(mime).name();
    String key = storage.key(tenantId, category, documentId, uploadId, "original");
    String bucket = storage.bucket(StorageService.Area.STAGING);
    UploadSession s = new UploadSession(uploadId, tenantId, documentId, newDocument, folderId, c.fileName().trim(), mime,
        c.sizeBytes(), c.checksumSha256() == null ? null : c.checksumSha256().toLowerCase(Locale.ROOT),
        single ? c.sizeBytes() : partSize, partCount, single ? "SINGLE" : "MULTIPART", storage.port().providerName(),
        bucket, key, u.userId(), Instant.now().plus(cfg.getUploadSessionTtl()));
    s.setVersionComment(c.comment());
    s.setCheckin(c.checkin());
    Map<String, Object> extra = new HashMap<>();
    if (c.metadata() != null) {
      extra.put("metadata", c.metadata());
    }
    if (c.tags() != null) {
      extra.put("tags", c.tags());
    }
    s.setMetadataJson(extra);
    if (!single) {
      s.setProviderUploadId(storage.port().initMultipart(bucket, key, mime));
    }
    sessions.save(s);
    audit.record("UPLOAD_INITIATED", "UPLOAD", uploadId, newDocument ? null : documentId,
        Map.of("fileName", s.getFileName(), "size", c.sizeBytes(), "strategy", s.getStrategy()));
    return view(s, List.of());
  }

  @Transactional
  public List<PartUrl> partUrls(UUID uploadId, List<Integer> partNumbers) {
    UploadSession s = loadOwn(uploadId);
    if (!s.isOpen()) {
      throw ApiException.conflict("UPLOAD_CLOSED", "Upload session is " + s.getStatus());
    }
    List<Integer> numbers = partNumbers == null || partNumbers.isEmpty()
        ? java.util.stream.IntStream.rangeClosed(1, Math.min(s.getPartCount(), 100)).boxed().toList() : partNumbers;
    if (numbers.size() > 1000) {
      throw ApiException.badRequest("TOO_MANY_PARTS", "Request at most 1000 part URLs at a time");
    }
    Instant exp = Instant.now().plus(props.getStorage().getUploadUrlTtl());
    List<PartUrl> urls = new ArrayList<>();
    for (int n : numbers) {
      if (n < 1 || n > s.getPartCount()) {
        throw ApiException.badRequest("INVALID_PART", "Part number out of range: " + n);
      }
      String url = "SINGLE".equals(s.getStrategy())
          ? storage.port().presignPut(s.getBucket(), s.getStagingKey(), s.getMimeType(), props.getStorage().getUploadUrlTtl()).toString()
          : storage.port().presignUploadPart(s.getBucket(), s.getStagingKey(), s.getProviderUploadId(), n,
              props.getStorage().getUploadUrlTtl()).toString();
      urls.add(new PartUrl(n, url, exp));
    }
    if ("INITIATED".equals(s.getStatus())) {
      s.setStatus("UPLOADING");
    }
    return urls;
  }

  @Transactional(readOnly = true)
  public UploadView get(UUID uploadId) {
    UploadSession s = loadOwn(uploadId);
    List<StoragePort.PartInfo> parts = List.of();
    if (s.isOpen() && "MULTIPART".equals(s.getStrategy())) {
      parts = storage.listParts(s.getBucket(), s.getStagingKey(), s.getProviderUploadId());
    }
    return view(s, parts);
  }

  @Transactional
  public CompleteResult complete(UUID uploadId, List<StoragePort.CompletedPart> parts) {
    CurrentUser u = Security.current();
    UploadSession s = loadOwn(uploadId);
    if ("COMPLETED".equals(s.getStatus())) {
      DocumentVersion v = versions.findByDocumentIdOrderByVersionNumberDesc(s.getDocumentId()).stream().findFirst().orElseThrow();
      return new CompleteResult(uploadId, s.getDocumentId(), v.getId(), v.getVersionNumber(), "COMPLETED");
    }
    if (!s.isOpen()) {
      throw ApiException.conflict("UPLOAD_CLOSED", "Upload session is " + s.getStatus());
    }
    if ("MULTIPART".equals(s.getStrategy())) {
      List<StoragePort.CompletedPart> effective = parts;
      if (effective == null || effective.isEmpty()) {
        effective = storage.listParts(s.getBucket(), s.getStagingKey(), s.getProviderUploadId()).stream()
            .map(p -> new StoragePort.CompletedPart(p.partNumber(), p.etag())).toList();
      }
      if (effective.size() != s.getPartCount()) {
        throw ApiException.badRequest("INCOMPLETE_UPLOAD", "Expected " + s.getPartCount() + " parts, got " + effective.size());
      }
      try {
        storage.port().completeMultipart(s.getBucket(), s.getStagingKey(), s.getProviderUploadId(), effective);
      } catch (RuntimeException e) {
        throw ApiException.badRequest("COMPLETE_FAILED", "Could not complete multipart upload: " + e.getMessage());
      }
    }
    StoragePort.ObjectStat stat = storage.port().stat(s.getBucket(), s.getStagingKey());
    if (stat == null) {
      throw ApiException.badRequest("OBJECT_MISSING", "No uploaded object found; upload the file before completing");
    }
    if (stat.size() != s.getDeclaredSize()) {
      s.setStatus("FAILED");
      storage.port().delete(s.getBucket(), s.getStagingKey());
      throw ApiException.badRequest("SIZE_MISMATCH", "Uploaded size " + stat.size() + " does not match declared " + s.getDeclaredSize());
    }

    StorageObject object = storage.register(s.getTenantId(), StorageService.Area.STAGING, s.getStagingKey(), stat.size(),
        s.getMimeType(), StorageObject.QUARANTINED);
    if (s.getDeclaredChecksum() != null) {
      object.setChecksumSha256(null); // verified by the security worker against the declared value
    }
    Document d;
    if (s.isNewDocument()) {
      Folder folder = s.getFolderId() == null ? null : folders.load(s.getFolderId());
      d = new Document(s.getDocumentId(), s.getTenantId(), folder, s.getFileName(), s.getMimeType(), u.userId(),
          folder != null && folder.getDepartmentId() != null ? folder.getDepartmentId() : u.departmentId());
      documents.saveAndFlush(d);
      Map<String, Object> extra = s.getMetadataJson() == null ? Map.of() : s.getMetadataJson();
      if (extra.get("metadata") instanceof Map<?, ?> m && !m.isEmpty()) {
        @SuppressWarnings("unchecked")
        Map<String, Object> md = (Map<String, Object>) m;
        metadata.saveDocumentMetadata(s.getTenantId(), d.getId(), null, metadata.validate(s.getTenantId(), null, md));
      }
      if (extra.get("tags") instanceof List<?> tags && !tags.isEmpty()) {
        metadata.setTags(s.getTenantId(), d.getId(), tags.stream().map(Object::toString).toList());
      }
    } else {
      d = documents.findForUpdate(s.getDocumentId()).orElseThrow(() -> ApiException.notFound("Document"));
      documentService.guardEditable(d, u, true);
      if (s.isCheckin() && d.isCheckedOut()) {
        d.checkOut(null);
      }
    }
    int next = versions.maxVersion(d.getId()) + 1;
    DocumentVersion v = new DocumentVersion(Ids.newId(), s.getTenantId(), d.getId(), next, object.getId(), stat.size(),
        s.getMimeType(), s.getFileName(), s.getVersionComment(), u.userId());
    versions.saveAndFlush(v);
    d.setUpdatedBy(u.userId());
    d.touch();
    s.setStatus("COMPLETED");
    s.setCompletedAt(Instant.now());
    outbox.publish(Topics.UPLOAD_COMPLETED, s.getTenantId(), d.getId(), v.getId(), Map.of(
        "uploadId", uploadId.toString(), "storageObjectId", object.getId().toString(),
        "bucket", object.getBucket(), "objectKey", object.getObjectKey(), "size", stat.size(),
        "mimeType", s.getMimeType(), "declaredChecksum", s.getDeclaredChecksum() == null ? "" : s.getDeclaredChecksum(),
        "newDocument", s.isNewDocument(), "uploadedBy", u.userId().toString()));
    audit.record(s.isNewDocument() ? "DOCUMENT_UPLOADED" : "DOCUMENT_VERSION_UPLOADED", "DOCUMENT", d.getId(), d.getId(),
        Map.of("version", next, "size", stat.size(), "fileName", s.getFileName()));
    return new CompleteResult(uploadId, d.getId(), v.getId(), next, "COMPLETED");
  }

  @Transactional
  public UploadView abort(UUID uploadId) {
    UploadSession s = loadOwn(uploadId);
    if (s.isOpen()) {
      abortStorage(s);
      s.setStatus("ABORTED");
      audit.record("UPLOAD_ABORTED", "UPLOAD", uploadId, null, Map.of());
    }
    return view(s, List.of());
  }

  @Transactional(readOnly = true)
  public List<UploadView> mine() {
    CurrentUser u = Security.current();
    List<UUID> ids = jdbc.queryForList("SELECT id FROM upload_sessions WHERE tenant_id = ? AND created_by = ? "
        + "ORDER BY created_at DESC LIMIT 50", UUID.class, u.requireTenant(), u.userId());
    return sessions.findAllById(ids).stream()
        .sorted((a, b) -> b.getCreatedAt().compareTo(a.getCreatedAt()))
        .map(s -> view(s, List.of())).toList();
  }

  /** Abandoned-upload cleanup: aborts expired sessions and removes their staged parts. */
  @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT1M")
  public void expireAbandoned() {
    List<UUID[]> expired = TenantContext.callAsSystem(() -> tx.execute(st -> jdbc.query(
        "SELECT id, tenant_id FROM upload_sessions WHERE status IN ('INITIATED','UPLOADING') AND expires_at < NOW() LIMIT 500",
        (rs, i) -> new UUID[] {rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)})));
    for (UUID[] e : expired) {
      TenantContext.runAs(e[1], () -> tx.executeWithoutResult(st -> sessions.findById(e[0]).ifPresent(s -> {
        try {
          abortStorage(s);
        } catch (RuntimeException ex) {
          log.warn("Abort of expired upload {} failed: {}", s.getId(), ex.getMessage());
        }
        s.setStatus("EXPIRED");
      })));
    }
    if (!expired.isEmpty()) {
      log.info("Expired {} abandoned upload sessions", expired.size());
    }
  }

  private void abortStorage(UploadSession s) {
    if ("MULTIPART".equals(s.getStrategy()) && s.getProviderUploadId() != null) {
      storage.port().abortMultipart(s.getBucket(), s.getStagingKey(), s.getProviderUploadId());
    } else {
      storage.port().delete(s.getBucket(), s.getStagingKey());
    }
  }

  private void checkQuota(UUID tenantId, long size) {
    Tenant t = tenants.findById(tenantId).orElseThrow();
    if (t.getStorageQuotaBytes() == null) {
      return;
    }
    Long used = jdbc.queryForObject("SELECT coalesce(sum(file_size), 0) FROM storage_objects WHERE tenant_id = ? "
        + "AND state <> 'DELETED'", Long.class, tenantId);
    if (used != null && used + size > t.getStorageQuotaBytes()) {
      throw new ApiException(org.springframework.http.HttpStatus.INSUFFICIENT_STORAGE, "QUOTA_EXCEEDED",
          "Tenant storage quota exceeded");
    }
  }

  private UploadSession loadOwn(UUID uploadId) {
    CurrentUser u = Security.current();
    UploadSession s = sessions.findById(uploadId).orElseThrow(() -> ApiException.notFound("Upload"));
    if (!s.getTenantId().equals(u.requireTenant()) || !s.getCreatedBy().equals(u.userId())) {
      throw ApiException.notFound("Upload");
    }
    return s;
  }

  private UploadView view(UploadSession s, List<StoragePort.PartInfo> parts) {
    return new UploadView(s.getId(), s.getDocumentId(), s.getStrategy(), s.getPartSize(), s.getPartCount(),
        s.getExpiresAt(), s.getStatus(), s.getFileName(), s.getDeclaredSize(), parts);
  }
}

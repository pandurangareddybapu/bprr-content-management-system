package com.bprr.ecm.content.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** API views of the content domain. */
public final class ContentViews {
  private ContentViews() {}

  public record PathItem(UUID id, String name) {}

  public record FolderView(UUID id, UUID parentId, String name, UUID ownerId, String ownerName, UUID departmentId,
                           boolean inheritAcl, Instant createdAt, Instant updatedAt, String permission,
                           List<PathItem> path) {}

  public record DocumentSummary(UUID id, UUID folderId, String name, String mimeType, String category, String status,
                                long sizeBytes, int versionNumber, UUID ownerId, String ownerName, Instant createdAt,
                                Instant updatedAt, Instant deletedAt, String thumbnailUrl) {}

  public record VersionView(UUID id, int versionNumber, long sizeBytes, String mimeType, String originalFilename,
                            String checksumSha256, String comment, String processingStatus, UUID createdBy,
                            String createdByName, Instant createdAt, UUID restoredFromId, boolean current) {}

  public record DocumentDetail(UUID id, UUID folderId, List<PathItem> path, String name, String description,
                               String mimeType, String category, String status, long sizeBytes,
                               VersionView currentVersion, UUID ownerId, String ownerName, UUID departmentId,
                               UUID checkedOutBy, String checkedOutByName, Instant checkedOutAt,
                               UUID retentionPolicyId, Instant retainUntil, boolean legalHold,
                               UUID metadataSchemaId, Map<String, Object> metadata, List<String> tags,
                               String permission, boolean inheritAcl, Instant createdAt, Instant updatedAt,
                               Instant deletedAt, String etag, String thumbnailUrl, String activeWorkflowId) {}

  public record FolderListing(FolderView folder, List<PathItem> path, List<FolderView> folders,
                              List<DocumentSummary> documents, String nextCursor) {}

  public record AccessUrl(String url, Instant expiresAt, String fileName, String contentType, long sizeBytes,
                          String kind) {}

  public record CommentView(UUID id, UUID authorId, String authorName, String body, Integer page, Instant createdAt) {}
}

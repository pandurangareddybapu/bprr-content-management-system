package com.bprr.ecm.search.application;

import com.bprr.ecm.content.application.ContentViews.DocumentSummary;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class SearchModels {
  private SearchModels() {}

  /** Search projection of one document (rebuildable from PostgreSQL). */
  public record SearchDocument(UUID tenantId, UUID documentId, String name, String description, String mimeType,
                               String category, String status, UUID ownerId, UUID departmentId, UUID folderId,
                               List<UUID> folderPath, List<UUID> aclPath, List<UUID> sharedWith, List<String> tags,
                               Map<String, Object> metadata, String metadataText, String content, int versionNumber,
                               long sizeBytes, Instant createdAt, Instant updatedAt, String createdBy) {}

  public record SearchRequest(String query, String scope, List<String> categories, List<String> mimeTypes,
                              List<String> statuses, UUID ownerId, UUID departmentId, UUID folderId,
                              List<String> tags, Instant createdFrom, Instant createdTo, Instant updatedFrom,
                              Instant updatedTo, Long sizeMin, Long sizeMax, Map<String, Object> metadata,
                              String sort, String cursor, Integer limit) {}

  /** Security context for pre-filtering in the engine. */
  public record AccessFilter(UUID tenantId, UUID userId, boolean bypass, List<UUID> aclResourceIds) {}

  public record Hit(UUID documentId, double score, String snippet) {}

  public record EnginePage(List<Hit> hits, String nextCursor, Long total, Map<String, Map<String, Long>> facets) {}

  public record SearchResultItem(DocumentSummary document, double score, String snippet) {}

  public record SearchResponse(List<SearchResultItem> items, String nextCursor, Long total,
                               Map<String, Map<String, Long>> facets, long tookMs, String engine) {}
}

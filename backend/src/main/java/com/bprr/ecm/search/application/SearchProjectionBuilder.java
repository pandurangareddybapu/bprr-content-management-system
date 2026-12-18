package com.bprr.ecm.search.application;

import com.bprr.ecm.common.util.Json;
import java.sql.Array;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Builds the search projection of a document from authoritative relational data. */
@Component
public class SearchProjectionBuilder {
  private final JdbcTemplate jdbc;

  public SearchProjectionBuilder(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** Returns null when the document should not be searchable (deleted, purged, unpublished). */
  public SearchModels.SearchDocument build(UUID documentId) {
    return jdbc.query("SELECT d.*, f.ancestor_ids, u.username AS creator, t.content AS text, m.metadata_json::text AS md "
            + "FROM documents d LEFT JOIN folders f ON f.id = d.folder_id JOIN users u ON u.id = d.created_by "
            + "LEFT JOIN document_text t ON t.version_id = d.current_version_id "
            + "LEFT JOIN document_metadata m ON m.document_id = d.id WHERE d.id = ?",
        rs -> {
          if (!rs.next() || rs.getTimestamp("deleted_at") != null || rs.getTimestamp("purged_at") != null
              || rs.getObject("current_version_id") == null) {
            return null;
          }
          UUID tenantId = rs.getObject("tenant_id", UUID.class);
          UUID folderId = rs.getObject("folder_id", UUID.class);
          List<UUID> folderPath = new java.util.ArrayList<>(uuids(rs.getArray("ancestor_ids")));
          if (folderId != null) {
            folderPath.add(folderId);
          }
          Map<String, Object> md = Json.readMap(rs.getString("md"));
          String mdText = md.values().stream().map(String::valueOf).collect(Collectors.joining(" "));
          return new SearchModels.SearchDocument(tenantId, documentId, rs.getString("name"), rs.getString("description"),
              rs.getString("mime_type"), rs.getString("content_category"), rs.getString("status"),
              rs.getObject("owner_id", UUID.class), rs.getObject("department_id", UUID.class), folderId, folderPath,
              uuids(rs.getArray("acl_path")), List.of(), List.of(), md, mdText, rs.getString("text"),
              rs.getInt("current_version_no"), rs.getLong("size_bytes"), rs.getTimestamp("created_at").toInstant(),
              rs.getTimestamp("updated_at").toInstant(), rs.getString("creator"));
        }, documentId);
  }

  public SearchModels.SearchDocument withRelations(SearchModels.SearchDocument d) {
    if (d == null) {
      return null;
    }
    List<String> tags = jdbc.queryForList("SELECT t.name FROM document_tag_mapping m JOIN tags t ON t.id = m.tag_id "
        + "WHERE m.document_id = ?", String.class, d.documentId());
    List<UUID> shared = jdbc.queryForList("SELECT shared_with_user_id FROM document_shares WHERE document_id = ? "
        + "AND share_type = 'USER' AND revoked_at IS NULL AND (expires_at IS NULL OR expires_at > NOW())", UUID.class,
        d.documentId());
    return new SearchModels.SearchDocument(d.tenantId(), d.documentId(), d.name(), d.description(), d.mimeType(),
        d.category(), d.status(), d.ownerId(), d.departmentId(), d.folderId(), d.folderPath(), d.aclPath(), shared, tags,
        d.metadata(), d.metadataText(), d.content(), d.versionNumber(), d.sizeBytes(), d.createdAt(), d.updatedAt(),
        d.createdBy());
  }

  private static List<UUID> uuids(Array arr) throws SQLException {
    if (arr == null) {
      return List.of();
    }
    Object o = arr.getArray();
    if (o instanceof UUID[] u) {
      return Arrays.asList(u);
    }
    return Arrays.stream((Object[]) o).map(x -> UUID.fromString(x.toString())).toList();
  }
}

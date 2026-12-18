package com.bprr.ecm.content.application;

import com.bprr.ecm.access.application.AccessService;
import com.bprr.ecm.common.api.ApiException;
import com.bprr.ecm.common.security.CurrentUser;
import com.bprr.ecm.common.security.Security;
import com.bprr.ecm.common.util.Cursor;
import com.bprr.ecm.content.application.ContentViews.DocumentSummary;
import com.bprr.ecm.storage.application.StoragePort;
import com.bprr.ecm.storage.application.StorageService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-side listing queries with security trimming in SQL and keyset (cursor)
 * pagination on a stable sort.
 */
@Service
public class DocumentQueryService {

  public enum Scope { ROOT, FOLDER, MINE, SHARED, RECENT, TRASH, MEDIA, DEPARTMENT, ALL }

  public record Filter(Scope scope, UUID folderId, String category, UUID departmentId, String sort) {}

  public record Page(List<DocumentSummary> items, String nextCursor) {}

  private final NamedParameterJdbcTemplate named;
  private final AccessService access;
  private final StorageService storage;

  public DocumentQueryService(NamedParameterJdbcTemplate named, AccessService access, StorageService storage) {
    this.named = named;
    this.access = access;
    this.storage = storage;
  }

  @Transactional(readOnly = true)
  public Page list(Filter filter, String cursor, Integer requestedLimit) {
    CurrentUser u = Security.current();
    int limit = Cursor.limit(requestedLimit, 50, 200);
    MapSqlParameterSource p = new MapSqlParameterSource("tenant", u.requireTenant()).addValue("limit", limit + 1)
        .addValue("me", u.userId());
    AccessService.Principals principals = access.principals(u);
    access.bind(p, principals);

    StringBuilder where = new StringBuilder("d.tenant_id = :tenant AND d.purged_at IS NULL");
    String sort = filter.sort() == null ? defaultSort(filter.scope()) : filter.sort();
    switch (filter.scope()) {
      case ROOT -> where.append(" AND d.folder_id IS NULL AND d.deleted_at IS NULL");
      case FOLDER -> {
        where.append(" AND d.folder_id = :folder AND d.deleted_at IS NULL");
        p.addValue("folder", filter.folderId());
      }
      case MINE -> where.append(" AND d.owner_id = :me AND d.deleted_at IS NULL");
      case SHARED -> where.append(" AND d.owner_id <> :me AND d.deleted_at IS NULL AND (EXISTS (SELECT 1 FROM document_shares s "
          + "WHERE s.tenant_id = d.tenant_id AND s.document_id = d.id AND s.share_type = 'USER' AND s.shared_with_user_id = :me "
          + "AND s.revoked_at IS NULL AND (s.expires_at IS NULL OR s.expires_at > NOW())) OR EXISTS (SELECT 1 FROM acl_entries a "
          + "WHERE a.tenant_id = d.tenant_id AND a.resource_id = d.id AND a.principal_type = 'USER' AND a.principal_id = :me))");
      case RECENT -> where.append(" AND d.deleted_at IS NULL");
      case TRASH -> {
        where.append(" AND d.deleted_at IS NOT NULL");
        if (!u.isTenantAdmin()) {
          where.append(" AND d.owner_id = :me");
        }
      }
      case MEDIA -> {
        where.append(" AND d.deleted_at IS NULL");
        if (filter.category() != null) {
          where.append(" AND d.content_category = :category");
          p.addValue("category", filter.category());
        } else {
          where.append(" AND d.content_category IN ('IMAGE','AUDIO','VIDEO')");
        }
      }
      case DEPARTMENT -> {
        UUID dept = filter.departmentId() != null ? filter.departmentId() : u.departmentId();
        if (dept == null) {
          return new Page(List.of(), null);
        }
        where.append(" AND d.deleted_at IS NULL AND d.department_id = :dept");
        p.addValue("dept", dept);
      }
      case ALL -> where.append(" AND d.deleted_at IS NULL");
      default -> throw new IllegalStateException();
    }
    if (filter.category() != null && filter.scope() != Scope.MEDIA) {
      where.append(" AND d.content_category = :category");
      p.addValue("category", filter.category());
    }
    if (filter.scope() != Scope.TRASH && filter.scope() != Scope.MINE) {
      where.append(" AND ").append(AccessService.readPredicate("d"));
    }

    String order;
    List<String> c;
    switch (sort) {
      case "name" -> {
        order = "lower(d.name) ASC, d.id ASC";
        c = Cursor.decode(cursor, 2);
        if (c != null) {
          where.append(" AND (lower(d.name), d.id) > (:c1, :c2::uuid)");
          p.addValue("c1", c.get(0)).addValue("c2", c.get(1));
        }
      }
      case "updated", "created", "deleted" -> {
        String col = sort.equals("updated") ? "d.updated_at" : sort.equals("created") ? "d.created_at" : "d.deleted_at";
        order = col + " DESC, d.id DESC";
        c = Cursor.decode(cursor, 2);
        if (c != null) {
          where.append(" AND (").append(col).append(", d.id) < (:c1::timestamptz, :c2::uuid)");
          p.addValue("c1", c.get(0)).addValue("c2", c.get(1));
        }
      }
      case "size" -> {
        order = "d.size_bytes DESC, d.id DESC";
        c = Cursor.decode(cursor, 2);
        if (c != null) {
          where.append(" AND (d.size_bytes, d.id) < (:c1::bigint, :c2::uuid)");
          p.addValue("c1", c.get(0)).addValue("c2", c.get(1));
        }
      }
      default -> throw ApiException.badRequest("INVALID_SORT", "Unsupported sort " + sort);
    }

    List<Row> rows = named.query(BASE_SELECT + " WHERE " + where + " ORDER BY " + order + " LIMIT :limit", p, this::row);
    String next = null;
    if (rows.size() > limit) {
      rows = rows.subList(0, limit);
      Row last = rows.get(rows.size() - 1);
      next = switch (sort) {
        case "name" -> Cursor.encode(last.summary.name().toLowerCase(), last.summary.id().toString());
        case "updated" -> Cursor.encode(last.summary.updatedAt().toString(), last.summary.id().toString());
        case "created" -> Cursor.encode(last.summary.createdAt().toString(), last.summary.id().toString());
        case "deleted" -> Cursor.encode(last.summary.deletedAt().toString(), last.summary.id().toString());
        default -> Cursor.encode(String.valueOf(last.summary.sizeBytes()), last.summary.id().toString());
      };
    }
    return new Page(withThumbnails(rows), next);
  }

  /** Hydrates documents by id (search results) applying the same security predicate. */
  @Transactional(readOnly = true)
  public Map<UUID, DocumentSummary> hydrate(Collection<UUID> ids) {
    if (ids.isEmpty()) {
      return Map.of();
    }
    CurrentUser u = Security.current();
    MapSqlParameterSource p = new MapSqlParameterSource("tenant", u.requireTenant()).addValue("ids", ids);
    access.bind(p, access.principals(u));
    List<Row> rows = named.query(BASE_SELECT + " WHERE d.tenant_id = :tenant AND d.id IN (:ids) AND d.deleted_at IS NULL "
        + "AND d.purged_at IS NULL AND " + AccessService.readPredicate("d"), p, this::row);
    Map<UUID, DocumentSummary> out = new HashMap<>();
    withThumbnails(rows).forEach(s -> out.put(s.id(), s));
    return out;
  }

  private static final String BASE_SELECT =
      "SELECT d.id, d.folder_id, d.name, d.mime_type, d.content_category, d.status, d.size_bytes, d.current_version_no, "
          + "d.owner_id, u.display_name AS owner_name, d.created_at, d.updated_at, d.deleted_at, "
          + "so.bucket AS thumb_bucket, so.object_key AS thumb_key "
          + "FROM documents d JOIN users u ON u.id = d.owner_id "
          + "LEFT JOIN document_renditions r ON r.version_id = d.current_version_id AND r.kind = 'THUMBNAIL' "
          + "LEFT JOIN storage_objects so ON so.id = r.storage_object_id";

  private record Row(DocumentSummary summary, String thumbBucket, String thumbKey) {}

  private Row row(ResultSet rs, int i) throws SQLException {
    Timestamp del = rs.getTimestamp("deleted_at");
    DocumentSummary s = new DocumentSummary(rs.getObject("id", UUID.class), rs.getObject("folder_id", UUID.class),
        rs.getString("name"), rs.getString("mime_type"), rs.getString("content_category"), rs.getString("status"),
        rs.getLong("size_bytes"), rs.getInt("current_version_no"), rs.getObject("owner_id", UUID.class),
        rs.getString("owner_name"), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant(),
        del == null ? null : del.toInstant(), null);
    return new Row(s, rs.getString("thumb_bucket"), rs.getString("thumb_key"));
  }

  private List<DocumentSummary> withThumbnails(List<Row> rows) {
    List<DocumentSummary> out = new ArrayList<>(rows.size());
    for (Row r : rows) {
      DocumentSummary s = r.summary();
      if (r.thumbKey() != null) {
        String url = storage.port().presignGet(r.thumbBucket(), r.thumbKey(), Duration.ofMinutes(10),
            new StoragePort.Download(null, "image/png", true)).toString();
        s = new DocumentSummary(s.id(), s.folderId(), s.name(), s.mimeType(), s.category(), s.status(), s.sizeBytes(),
            s.versionNumber(), s.ownerId(), s.ownerName(), s.createdAt(), s.updatedAt(), s.deletedAt(), url);
      }
      out.add(s);
    }
    return out;
  }

  private static String defaultSort(Scope scope) {
    return switch (scope) {
      case ROOT, FOLDER -> "name";
      case TRASH -> "deleted";
      default -> "updated";
    };
  }

  static Instant parseInstant(String s) {
    return Instant.parse(s);
  }
}

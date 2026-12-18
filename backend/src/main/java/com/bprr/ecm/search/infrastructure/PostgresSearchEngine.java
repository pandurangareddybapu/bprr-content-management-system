package com.bprr.ecm.search.infrastructure;

import com.bprr.ecm.access.application.AccessService;
import com.bprr.ecm.common.security.Security;
import com.bprr.ecm.common.util.Cursor;
import com.bprr.ecm.common.util.Json;
import com.bprr.ecm.search.application.SearchEngine;
import com.bprr.ecm.search.application.SearchModels;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Built-in full-text search over the {@code search_documents} projection
 * (tsvector + GIN). Suitable for pilots and small/medium tenants; switch to
 * OpenSearch for large-scale discovery. Security trimming is applied in SQL.
 */
@Component
@ConditionalOnProperty(prefix = "ecm.search", name = "engine", havingValue = "postgres", matchIfMissing = true)
public class PostgresSearchEngine implements SearchEngine {

  private final NamedParameterJdbcTemplate named;
  private final AccessService access;

  public PostgresSearchEngine(NamedParameterJdbcTemplate named, AccessService access) {
    this.named = named;
    this.access = access;
  }

  @Override
  public String name() {
    return "postgres";
  }

  @Override
  public void index(SearchModels.SearchDocument doc) {
    // The search_documents projection maintained by SearchIndexer is this engine's index.
  }

  @Override
  public void delete(UUID tenantId, UUID documentId) {
    // handled by SearchIndexer
  }

  @Override
  public SearchModels.EnginePage search(SearchModels.SearchRequest r, SearchModels.AccessFilter acc) {
    int limit = Cursor.limit(r.limit(), 25, 100);
    MapSqlParameterSource p = new MapSqlParameterSource("tenant", acc.tenantId()).addValue("limit", limit + 1);
    access.bind(p, access.principals(Security.current()));
    StringBuilder where = new StringBuilder(
        "d.tenant_id = :tenant AND d.deleted_at IS NULL AND d.purged_at IS NULL AND d.current_version_id IS NOT NULL AND ")
        .append(AccessService.readPredicate("d"));
    String q = r.query() == null ? "" : r.query().trim();
    boolean hasQuery = !q.isEmpty();
    String scope = r.scope() == null ? "all" : r.scope().toLowerCase(Locale.ROOT);
    String vector = "documents".equals(scope) ? "ts_filter(s.tsv, '{a,b,c}')" : "s.tsv";
    String rankExpr = "0::real";
    if (hasQuery) {
      p.addValue("q", q).addValue("qlike", "%" + q.toLowerCase(Locale.ROOT).replace("%", "\\%").replace("_", "\\_") + "%");
      where.append(" AND (").append(vector).append(" @@ websearch_to_tsquery('english', :q) OR lower(d.name) LIKE :qlike)");
      rankExpr = "(coalesce(ts_rank_cd(" + vector + ", websearch_to_tsquery('english', :q), 32), 0) "
          + "+ CASE WHEN lower(d.name) LIKE :qlike THEN 1 ELSE 0 END)::real";
    }
    if ("media".equals(scope)) {
      where.append(" AND d.content_category IN ('IMAGE','AUDIO','VIDEO')");
    }
    filters(r, p, where);

    String sort = r.sort() == null ? (hasQuery ? "relevance" : "updated") : r.sort();
    String sortExpr = switch (sort) {
      case "relevance" -> "rank";
      case "name" -> "lname";
      case "created" -> "created_at";
      default -> "updated_at";
    };
    String direction = "name".equals(sort) ? "ASC" : "DESC";
    String cmp = "ASC".equals(direction) ? ">" : "<";
    String cast = switch (sort) {
      case "relevance" -> "::real";
      case "name" -> "::text";
      default -> "::timestamptz";
    };
    List<String> c = Cursor.decode(r.cursor(), 2);
    String cursorCond = "";
    if (c != null) {
      cursorCond = " WHERE (" + sortExpr + ", id) " + cmp + " (:c1" + cast + ", :c2::uuid)";
      p.addValue("c1", c.get(0)).addValue("c2", c.get(1));
    }
    String hits = "SELECT d.id, " + rankExpr + " AS rank, lower(d.name) AS lname, d.created_at, d.updated_at "
        + "FROM documents d LEFT JOIN search_documents s ON s.document_id = d.id WHERE " + where;
    String sql = "WITH hits AS (" + hits + ") SELECT id, rank, lname, created_at, updated_at FROM hits" + cursorCond
        + " ORDER BY " + sortExpr + " " + direction + ", id " + direction + " LIMIT :limit";
    List<Object[]> rows = named.query(sql, p, (rs, i) -> new Object[] {
        rs.getObject("id", UUID.class), rs.getFloat("rank"), rs.getString("lname"),
        rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant()});
    String next = null;
    if (rows.size() > limit) {
      rows = rows.subList(0, limit);
      Object[] last = rows.get(limit - 1);
      Object key = switch (sort) {
        case "relevance" -> String.valueOf(last[1]);
        case "name" -> last[2];
        case "created" -> last[3].toString();
        default -> last[4].toString();
      };
      next = Cursor.encode(key, last[0].toString());
    }
    Map<UUID, String> snippets = new LinkedHashMap<>();
    if (hasQuery && !rows.isEmpty()) {
      MapSqlParameterSource sp = new MapSqlParameterSource("ids", rows.stream().map(x -> (UUID) x[0]).toList())
          .addValue("q", q).addValue("tenant", acc.tenantId());
      named.query("SELECT document_id, ts_headline('english', left(coalesce(content_text, description, ''), 200000), "
              + "websearch_to_tsquery('english', :q), 'MaxWords=30, MinWords=10, MaxFragments=2, StartSel=<mark>, StopSel=</mark>') "
              + "FROM search_documents WHERE tenant_id = :tenant AND document_id IN (:ids)", sp,
          rs -> {
            snippets.put(rs.getObject(1, UUID.class), sanitize(rs.getString(2)));
          });
    }
    List<SearchModels.Hit> out = new ArrayList<>();
    for (Object[] row : rows) {
      UUID id = (UUID) row[0];
      out.add(new SearchModels.Hit(id, ((Float) row[1]).doubleValue(), snippets.get(id)));
    }
    Long total = null;
    Map<String, Map<String, Long>> facets = Map.of();
    if (c == null) {
      String base = "FROM documents d LEFT JOIN search_documents s ON s.document_id = d.id WHERE " + where;
      total = named.queryForObject("SELECT count(*) " + base, p, Long.class);
      Map<String, Long> categories = new LinkedHashMap<>();
      named.query("SELECT d.content_category, count(*) " + base + " GROUP BY 1 ORDER BY 2 DESC", p,
          rs -> {
            categories.put(rs.getString(1), rs.getLong(2));
          });
      Map<String, Long> tags = new LinkedHashMap<>();
      named.query("SELECT t.name, count(*) FROM document_tag_mapping m JOIN tags t ON t.id = m.tag_id "
          + "WHERE m.document_id IN (SELECT d.id " + base + ") GROUP BY 1 ORDER BY 2 DESC LIMIT 15", p,
          rs -> {
            tags.put(rs.getString(1), rs.getLong(2));
          });
      Map<String, Long> types = new LinkedHashMap<>();
      named.query("SELECT coalesce(d.mime_type, 'unknown'), count(*) " + base + " GROUP BY 1 ORDER BY 2 DESC LIMIT 10", p,
          rs -> {
            types.put(rs.getString(1), rs.getLong(2));
          });
      facets = Map.of("category", categories, "tags", tags, "mimeType", types);
    }
    return new SearchModels.EnginePage(out, next, total, facets);
  }

  private static void filters(SearchModels.SearchRequest r, MapSqlParameterSource p, StringBuilder where) {
    if (r.categories() != null && !r.categories().isEmpty()) {
      where.append(" AND d.content_category IN (:categories)");
      p.addValue("categories", r.categories().stream().map(x -> x.toUpperCase(Locale.ROOT)).toList());
    }
    if (r.mimeTypes() != null && !r.mimeTypes().isEmpty()) {
      where.append(" AND d.mime_type IN (:mimeTypes)");
      p.addValue("mimeTypes", r.mimeTypes());
    }
    if (r.statuses() != null && !r.statuses().isEmpty()) {
      where.append(" AND d.status IN (:statuses)");
      p.addValue("statuses", r.statuses());
    }
    if (r.ownerId() != null) {
      where.append(" AND d.owner_id = :ownerId");
      p.addValue("ownerId", r.ownerId());
    }
    if (r.departmentId() != null) {
      where.append(" AND d.department_id = :departmentId");
      p.addValue("departmentId", r.departmentId());
    }
    if (r.folderId() != null) {
      where.append(" AND d.folder_id IN (SELECT f.id FROM folders f WHERE f.tenant_id = :tenant AND "
          + "(f.id = :folderId OR :folderId = ANY(f.ancestor_ids)))");
      p.addValue("folderId", r.folderId());
    }
    if (r.tags() != null && !r.tags().isEmpty()) {
      where.append(" AND (SELECT count(DISTINCT lower(t.name)) FROM document_tag_mapping m JOIN tags t ON t.id = m.tag_id "
          + "WHERE m.document_id = d.id AND lower(t.name) IN (:tags)) = :tagCount");
      List<String> tags = r.tags().stream().map(x -> x.toLowerCase(Locale.ROOT)).distinct().toList();
      p.addValue("tags", tags).addValue("tagCount", tags.size());
    }
    if (r.createdFrom() != null) {
      where.append(" AND d.created_at >= :createdFrom");
      p.addValue("createdFrom", java.sql.Timestamp.from(r.createdFrom()));
    }
    if (r.createdTo() != null) {
      where.append(" AND d.created_at < :createdTo");
      p.addValue("createdTo", java.sql.Timestamp.from(r.createdTo()));
    }
    if (r.updatedFrom() != null) {
      where.append(" AND d.updated_at >= :updatedFrom");
      p.addValue("updatedFrom", java.sql.Timestamp.from(r.updatedFrom()));
    }
    if (r.updatedTo() != null) {
      where.append(" AND d.updated_at < :updatedTo");
      p.addValue("updatedTo", java.sql.Timestamp.from(r.updatedTo()));
    }
    if (r.sizeMin() != null) {
      where.append(" AND d.size_bytes >= :sizeMin");
      p.addValue("sizeMin", r.sizeMin());
    }
    if (r.sizeMax() != null) {
      where.append(" AND d.size_bytes <= :sizeMax");
      p.addValue("sizeMax", r.sizeMax());
    }
    if (r.metadata() != null && !r.metadata().isEmpty()) {
      where.append(" AND EXISTS (SELECT 1 FROM document_metadata dm WHERE dm.document_id = d.id "
          + "AND dm.metadata_json @> CAST(:metadata AS jsonb))");
      p.addValue("metadata", Json.write(r.metadata()));
    }
  }

  /** Keeps only the {@code <mark>} tags produced by ts_headline; escapes everything else. */
  static String sanitize(String headline) {
    if (headline == null) {
      return null;
    }
    String escaped = headline.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    return escaped.replace("&lt;mark&gt;", "<mark>").replace("&lt;/mark&gt;", "</mark>");
  }
}

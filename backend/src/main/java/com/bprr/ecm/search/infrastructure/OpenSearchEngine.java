package com.bprr.ecm.search.infrastructure;

import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.common.util.Cursor;
import com.bprr.ecm.common.util.Json;
import com.bprr.ecm.search.application.SearchEngine;
import com.bprr.ecm.search.application.SearchModels;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * OpenSearch adapter. Index {@code <prefix>documents-v1} behind alias
 * {@code <prefix>documents} (reindex by creating v2 and switching the alias).
 * Every query carries a tenant filter and an authorization pre-filter
 * (owner, ACL path, user shares); results are re-verified in PostgreSQL.
 */
@Component
@ConditionalOnProperty(prefix = "ecm.search", name = "engine", havingValue = "opensearch")
public class OpenSearchEngine implements SearchEngine {
  private static final Logger log = LoggerFactory.getLogger(OpenSearchEngine.class);

  private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
  private final EcmProperties props;

  public OpenSearchEngine(EcmProperties props) {
    this.props = props;
  }

  private String alias() {
    return props.getSearch().getIndexPrefix() + "documents";
  }

  private String index() {
    return alias() + "-v1";
  }

  @Override
  public String name() {
    return "opensearch";
  }

  @Override
  public void ensureReady() {
    try {
      HttpResponse<String> head = send("HEAD", "/" + alias(), null);
      if (head.statusCode() == 200) {
        return;
      }
      Map<String, Object> keyword = Map.of("type", "keyword");
      Map<String, Object> mappings = Map.of("dynamic", "strict", "properties", Map.ofEntries(
          Map.entry("tenantId", keyword), Map.entry("documentId", keyword),
          Map.entry("name", Map.of("type", "text", "analyzer", "english", "fields",
              Map.of("raw", Map.of("type", "keyword", "normalizer", "lowercase")))),
          Map.entry("description", Map.of("type", "text", "analyzer", "english")),
          Map.entry("content", Map.of("type", "text", "analyzer", "english")),
          Map.entry("metadataText", Map.of("type", "text", "analyzer", "english")),
          Map.entry("metadata", Map.of("type", "flat_object")),
          Map.entry("tags", Map.of("type", "keyword", "normalizer", "lowercase")),
          Map.entry("category", keyword), Map.entry("mimeType", keyword), Map.entry("status", keyword),
          Map.entry("ownerId", keyword), Map.entry("departmentId", keyword), Map.entry("folderId", keyword),
          Map.entry("folderPath", keyword), Map.entry("aclPath", keyword), Map.entry("sharedWith", keyword),
          Map.entry("createdBy", keyword), Map.entry("versionNumber", Map.of("type", "integer")),
          Map.entry("sizeBytes", Map.of("type", "long")), Map.entry("createdAt", Map.of("type", "date")),
          Map.entry("updatedAt", Map.of("type", "date"))));
      Map<String, Object> body = Map.of(
          "settings", Map.of("number_of_shards", 1, "number_of_replicas", 1,
              "analysis", Map.of("normalizer", Map.of("lowercase", Map.of("type", "custom", "filter", List.of("lowercase"))))),
          "mappings", mappings,
          "aliases", Map.of(alias(), Map.of()));
      HttpResponse<String> r = send("PUT", "/" + index(), Json.write(body));
      if (r.statusCode() >= 300 && !r.body().contains("resource_already_exists")) {
        throw new IllegalStateException("Cannot create index: " + r.body());
      }
      log.info("Created OpenSearch index {} with alias {}", index(), alias());
    } catch (Exception e) {
      log.warn("OpenSearch not ready: {}", e.getMessage());
    }
  }

  @Override
  public void index(SearchModels.SearchDocument d) {
    Map<String, Object> doc = new HashMap<>();
    doc.put("tenantId", d.tenantId().toString());
    doc.put("documentId", d.documentId().toString());
    doc.put("name", d.name());
    doc.put("description", d.description());
    doc.put("content", d.content());
    doc.put("metadataText", d.metadataText());
    doc.put("metadata", d.metadata());
    doc.put("tags", d.tags());
    doc.put("category", d.category());
    doc.put("mimeType", d.mimeType());
    doc.put("status", d.status());
    doc.put("ownerId", d.ownerId().toString());
    doc.put("departmentId", d.departmentId() == null ? null : d.departmentId().toString());
    doc.put("folderId", d.folderId() == null ? null : d.folderId().toString());
    doc.put("folderPath", d.folderPath().stream().map(UUID::toString).toList());
    doc.put("aclPath", d.aclPath().stream().map(UUID::toString).toList());
    doc.put("sharedWith", d.sharedWith().stream().map(UUID::toString).toList());
    doc.put("createdBy", d.createdBy());
    doc.put("versionNumber", d.versionNumber());
    doc.put("sizeBytes", d.sizeBytes());
    doc.put("createdAt", d.createdAt().toString());
    doc.put("updatedAt", d.updatedAt().toString());
    HttpResponse<String> r = send("PUT", "/" + alias() + "/_doc/" + d.documentId() + "?routing=" + d.tenantId(),
        Json.write(doc));
    if (r.statusCode() >= 300) {
      throw new IllegalStateException("OpenSearch index failed: " + r.statusCode() + " " + r.body());
    }
  }

  @Override
  public void delete(UUID tenantId, UUID documentId) {
    HttpResponse<String> r = send("DELETE", "/" + alias() + "/_doc/" + documentId + "?routing=" + tenantId, null);
    if (r.statusCode() >= 300 && r.statusCode() != 404) {
      throw new IllegalStateException("OpenSearch delete failed: " + r.body());
    }
  }

  @Override
  public SearchModels.EnginePage search(SearchModels.SearchRequest r, SearchModels.AccessFilter acc) {
    int limit = Cursor.limit(r.limit(), 25, 100);
    List<Object> filter = new ArrayList<>();
    filter.add(term("tenantId", acc.tenantId().toString()));
    if (!acc.bypass()) {
      List<Object> should = new ArrayList<>();
      should.add(term("ownerId", acc.userId().toString()));
      should.add(term("sharedWith", acc.userId().toString()));
      if (!acc.aclResourceIds().isEmpty()) {
        should.add(Map.of("terms", Map.of("aclPath", acc.aclResourceIds().stream().map(UUID::toString).toList())));
      }
      filter.add(Map.of("bool", Map.of("should", should, "minimum_should_match", 1)));
    }
    String scope = r.scope() == null ? "all" : r.scope().toLowerCase(Locale.ROOT);
    if ("media".equals(scope)) {
      filter.add(Map.of("terms", Map.of("category", List.of("IMAGE", "AUDIO", "VIDEO"))));
    }
    if (r.categories() != null && !r.categories().isEmpty()) {
      filter.add(Map.of("terms", Map.of("category", r.categories().stream().map(x -> x.toUpperCase(Locale.ROOT)).toList())));
    }
    if (r.mimeTypes() != null && !r.mimeTypes().isEmpty()) {
      filter.add(Map.of("terms", Map.of("mimeType", r.mimeTypes())));
    }
    if (r.statuses() != null && !r.statuses().isEmpty()) {
      filter.add(Map.of("terms", Map.of("status", r.statuses())));
    }
    if (r.ownerId() != null) {
      filter.add(term("ownerId", r.ownerId().toString()));
    }
    if (r.departmentId() != null) {
      filter.add(term("departmentId", r.departmentId().toString()));
    }
    if (r.folderId() != null) {
      filter.add(term("folderPath", r.folderId().toString()));
    }
    if (r.tags() != null) {
      r.tags().forEach(t -> filter.add(term("tags", t.toLowerCase(Locale.ROOT))));
    }
    range(filter, "createdAt", r.createdFrom(), r.createdTo());
    range(filter, "updatedAt", r.updatedFrom(), r.updatedTo());
    if (r.sizeMin() != null || r.sizeMax() != null) {
      Map<String, Object> rg = new HashMap<>();
      if (r.sizeMin() != null) {
        rg.put("gte", r.sizeMin());
      }
      if (r.sizeMax() != null) {
        rg.put("lte", r.sizeMax());
      }
      filter.add(Map.of("range", Map.of("sizeBytes", rg)));
    }
    if (r.metadata() != null) {
      r.metadata().forEach((k, v) -> filter.add(term("metadata." + k, String.valueOf(v))));
    }
    Map<String, Object> bool = new HashMap<>();
    bool.put("filter", filter);
    boolean hasQuery = r.query() != null && !r.query().isBlank();
    if (hasQuery) {
      List<String> fields = "documents".equals(scope)
          ? List.of("name^4", "tags^3", "description^2", "metadataText")
          : List.of("name^4", "tags^3", "description^2", "metadataText", "content");
      bool.put("must", List.of(Map.of("multi_match", Map.of("query", r.query(), "fields", fields,
          "type", "best_fields", "operator", "and"))));
    }
    String sort = r.sort() == null ? (hasQuery ? "relevance" : "updated") : r.sort();
    List<Object> sortSpec = switch (sort) {
      case "relevance" -> List.of(Map.of("_score", "desc"), Map.of("documentId", "desc"));
      case "name" -> List.of(Map.of("name.raw", "asc"), Map.of("documentId", "asc"));
      case "created" -> List.of(Map.of("createdAt", "desc"), Map.of("documentId", "desc"));
      default -> List.of(Map.of("updatedAt", "desc"), Map.of("documentId", "desc"));
    };
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("size", limit + 1);
    body.put("query", Map.of("bool", bool));
    body.put("sort", sortSpec);
    body.put("_source", false);
    body.put("track_total_hits", true);
    if (hasQuery) {
      body.put("highlight", Map.of("pre_tags", List.of("<mark>"), "post_tags", List.of("</mark>"),
          "encoder", "html", "fields", Map.of("content", Map.of("fragment_size", 160, "number_of_fragments", 2),
              "description", Map.of())));
    }
    if (r.cursor() != null && !r.cursor().isBlank()) {
      body.put("search_after", Cursor.decode(r.cursor(), 2));
    } else {
      body.put("aggs", Map.of(
          "category", Map.of("terms", Map.of("field", "category", "size", 10)),
          "tags", Map.of("terms", Map.of("field", "tags", "size", 15)),
          "mimeType", Map.of("terms", Map.of("field", "mimeType", "size", 10))));
    }
    HttpResponse<String> resp = send("POST", "/" + alias() + "/_search?routing=" + acc.tenantId(), Json.write(body));
    if (resp.statusCode() >= 300) {
      throw new IllegalStateException("OpenSearch query failed: " + resp.body());
    }
    JsonNode root;
    try {
      root = Json.MAPPER.readTree(resp.body());
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
    List<SearchModels.Hit> hits = new ArrayList<>();
    String next = null;
    JsonNode arr = root.path("hits").path("hits");
    for (int i = 0; i < arr.size() && i < limit; i++) {
      JsonNode h = arr.get(i);
      String snippet = null;
      JsonNode hl = h.path("highlight");
      if (hl.has("content")) {
        snippet = String.join(" … ", Json.MAPPER.convertValue(hl.get("content"), String[].class));
      } else if (hl.has("description")) {
        snippet = hl.get("description").get(0).asText();
      }
      hits.add(new SearchModels.Hit(UUID.fromString(h.get("_id").asText()), h.path("_score").asDouble(0), snippet));
    }
    if (arr.size() > limit) {
      JsonNode s = arr.get(limit - 1).path("sort");
      next = Cursor.encode(s.get(0).isNumber() ? s.get(0).numberValue() : s.get(0).asText(), s.get(1).asText());
    }
    Map<String, Map<String, Long>> facets = new LinkedHashMap<>();
    JsonNode aggs = root.path("aggregations");
    aggs.fieldNames().forEachRemaining(name -> {
      Map<String, Long> buckets = new LinkedHashMap<>();
      aggs.get(name).path("buckets").forEach(b -> buckets.put(b.get("key").asText(), b.get("doc_count").asLong()));
      facets.put(name, buckets);
    });
    Long total = root.path("hits").path("total").has("value") ? root.path("hits").path("total").get("value").asLong() : null;
    return new SearchModels.EnginePage(hits, next, total, facets);
  }

  private static Map<String, Object> term(String field, Object value) {
    return Map.of("term", Map.of(field, value));
  }

  private static void range(List<Object> filter, String field, java.time.Instant from, java.time.Instant to) {
    if (from == null && to == null) {
      return;
    }
    Map<String, Object> rg = new HashMap<>();
    if (from != null) {
      rg.put("gte", from.toString());
    }
    if (to != null) {
      rg.put("lt", to.toString());
    }
    filter.add(Map.of("range", Map.of(field, rg)));
  }

  private HttpResponse<String> send(String method, String path, String body) {
    try {
      HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(props.getSearch().getOpensearchUrl() + path))
          .timeout(Duration.ofSeconds(30))
          .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
              : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
      if (body != null) {
        b.header("Content-Type", "application/json");
      }
      String user = props.getSearch().getOpensearchUsername();
      if (user != null && !user.isBlank()) {
        b.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(
            (user + ":" + props.getSearch().getOpensearchPassword()).getBytes(StandardCharsets.UTF_8)));
      }
      return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    } catch (Exception e) {
      throw new IllegalStateException("OpenSearch request failed: " + e.getMessage(), e);
    }
  }
}

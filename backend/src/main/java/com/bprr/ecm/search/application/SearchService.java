package com.bprr.ecm.search.application;

import com.bprr.ecm.access.application.AccessService;
import com.bprr.ecm.audit.application.AuditService;
import com.bprr.ecm.common.security.CurrentUser;
import com.bprr.ecm.common.security.Security;
import com.bprr.ecm.content.application.ContentViews.DocumentSummary;
import com.bprr.ecm.content.application.DocumentQueryService;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Search API: engine query with tenant + authorization pre-filter, then
 * re-verification of every hit against PostgreSQL before results are returned.
 */
@Service
public class SearchService {

  private final SearchEngine engine;
  private final AccessService access;
  private final DocumentQueryService documents;
  private final AuditService audit;
  private final JdbcTemplate jdbc;

  public SearchService(SearchEngine engine, AccessService access, DocumentQueryService documents, AuditService audit,
                       JdbcTemplate jdbc) {
    this.engine = engine;
    this.access = access;
    this.documents = documents;
    this.audit = audit;
    this.jdbc = jdbc;
  }

  @Transactional(readOnly = true)
  public SearchModels.SearchResponse search(SearchModels.SearchRequest request) {
    long start = System.nanoTime();
    CurrentUser u = Security.current();
    AccessService.Principals p = access.principals(u);
    boolean bypass = p.admin() || p.readAll();
    SearchModels.AccessFilter filter = new SearchModels.AccessFilter(u.requireTenant(), u.userId(), bypass,
        bypass ? List.of() : access.aclResourceIds(p));
    SearchModels.EnginePage page = engine.search(request, filter);
    Map<UUID, DocumentSummary> verified = documents.hydrate(page.hits().stream().map(SearchModels.Hit::documentId).toList());
    List<SearchModels.SearchResultItem> items = new ArrayList<>();
    for (SearchModels.Hit h : page.hits()) {
      DocumentSummary d = verified.get(h.documentId());
      if (d != null) {
        items.add(new SearchModels.SearchResultItem(d, h.score(), h.snippet()));
      }
    }
    if (request.query() != null && !request.query().isBlank()) {
      audit.record("SEARCH_EXECUTED", "SEARCH", null, null,
          Map.of("scope", String.valueOf(request.scope()), "results", items.size()));
    }
    return new SearchModels.SearchResponse(items, page.nextCursor(), page.total(), page.facets(),
        (System.nanoTime() - start) / 1_000_000, engine.name());
  }

  /** Name-prefix suggestions over readable documents. */
  @Transactional(readOnly = true)
  public List<String> suggest(String prefix) {
    if (prefix == null || prefix.isBlank()) {
      return List.of();
    }
    CurrentUser u = Security.current();
    org.springframework.jdbc.core.namedparam.MapSqlParameterSource params =
        new org.springframework.jdbc.core.namedparam.MapSqlParameterSource("tenant", u.requireTenant())
            .addValue("q", "%" + prefix.toLowerCase(Locale.ROOT).replace("%", "\\%").replace("_", "\\_") + "%");
    access.bind(params, access.principals(u));
    return new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc).queryForList(
        "SELECT DISTINCT d.name FROM documents d WHERE d.tenant_id = :tenant AND d.deleted_at IS NULL "
            + "AND d.purged_at IS NULL AND lower(d.name) LIKE :q AND " + AccessService.readPredicate("d")
            + " ORDER BY d.name LIMIT 10", params, String.class);
  }
}

package com.bprr.ecm.search.application;

import java.util.UUID;

/** Search engine port. The engine is a derived projection, never the source of truth. */
public interface SearchEngine {
  String name();

  void index(SearchModels.SearchDocument doc);

  void delete(UUID tenantId, UUID documentId);

  SearchModels.EnginePage search(SearchModels.SearchRequest request, SearchModels.AccessFilter access);

  /** Creates indexes/aliases if needed. */
  default void ensureReady() {}
}

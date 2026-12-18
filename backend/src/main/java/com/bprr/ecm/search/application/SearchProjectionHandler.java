package com.bprr.ecm.search.application;

import com.bprr.ecm.events.DomainEvent;
import com.bprr.ecm.events.EventHandler;
import com.bprr.ecm.events.Topics;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Keeps the search projection in sync with metadata, ACL, move and delete events. */
@Component
public class SearchProjectionHandler implements EventHandler {
  private final SearchIndexer indexer;

  public SearchProjectionHandler(SearchIndexer indexer) {
    this.indexer = indexer;
  }

  @Override
  public String consumerName() {
    return "search-projection";
  }

  @Override
  public Set<String> topics() {
    return Set.of(Topics.DOCUMENT_UPDATED, Topics.DOCUMENT_DELETED);
  }

  @Override
  public void handle(DomainEvent event) {
    if (Topics.DOCUMENT_DELETED.equals(event.type())) {
      indexer.remove(event.tenantId(), event.documentId());
    } else {
      indexer.reindex(event.documentId());
    }
  }
}

package com.bprr.ecm.search.application;

import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.events.DomainEvent;
import com.bprr.ecm.events.OutboxService;
import com.bprr.ecm.events.Topics;
import com.bprr.ecm.processing.application.JobContext;
import com.bprr.ecm.processing.application.JobStore;
import com.bprr.ecm.processing.application.JobWorker;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Pipeline step that (re)projects a processed version into the search index. */
@Component
public class IndexWorker extends JobWorker<Boolean> {
  private final SearchIndexer indexer;

  public IndexWorker(JobStore jobs, OutboxService outbox, JdbcTemplate jdbc, EcmProperties props,
                     PlatformTransactionManager tm, MeterRegistry meters, SearchIndexer indexer) {
    super(jobs, outbox, jdbc, props, tm, meters);
    this.indexer = indexer;
  }

  @Override
  public String consumerName() {
    return "search-index-worker";
  }

  @Override
  protected String jobType(DomainEvent event) {
    return "INDEX";
  }

  @Override
  protected String requestTopic() {
    return Topics.INDEX_REQUESTED;
  }

  @Override
  protected String completedTopic() {
    return Topics.INDEX_COMPLETED;
  }

  @Override
  protected Outcome<Boolean> execute(JobContext ctx) {
    return Outcome.done(Boolean.TRUE, Map.of("engine", "projection"));
  }

  @Override
  protected void commit(JobContext ctx, Boolean ignored) {
    indexer.reindex(ctx.documentId());
  }
}

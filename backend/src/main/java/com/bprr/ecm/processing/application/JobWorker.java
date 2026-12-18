package com.bprr.ecm.processing.application;

import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.events.DomainEvent;
import com.bprr.ecm.events.EventHandler;
import com.bprr.ecm.events.OutboxService;
import com.bprr.ecm.events.Topics;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Template for idempotent processing workers:
 * claim job (short tx) -> execute without holding a DB transaction ->
 * commit result + job state + completion event atomically (short tx).
 * Failures are retried with exponential backoff through the delayed outbox
 * and end in DEAD state + {@code content.processing.failed} after max attempts.
 */
public abstract class JobWorker<R> implements EventHandler {

  /** Outcome of {@link #execute}: a result payload, or a skip with reason. */
  public record Outcome<R>(R value, boolean skipped, String skipReason, Map<String, Object> eventData) {
    public static <R> Outcome<R> done(R value, Map<String, Object> eventData) {
      return new Outcome<>(value, false, null, eventData);
    }
    public static <R> Outcome<R> skip(String reason) {
      return new Outcome<>(null, true, reason, Map.of("skipped", true, "reason", reason));
    }
  }

  protected final Logger log = LoggerFactory.getLogger(getClass());
  protected final JobStore jobs;
  protected final OutboxService outbox;
  protected final JdbcTemplate jdbc;
  protected final EcmProperties props;
  private final TransactionTemplate txNew;
  private final TransactionTemplate txNone;
  private final MeterRegistry meters;

  protected JobWorker(JobStore jobs, OutboxService outbox, JdbcTemplate jdbc, EcmProperties props,
                      PlatformTransactionManager tm, MeterRegistry meters) {
    this.jobs = jobs;
    this.outbox = outbox;
    this.jdbc = jdbc;
    this.props = props;
    this.meters = meters;
    this.txNew = new TransactionTemplate(tm);
    this.txNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.txNone = new TransactionTemplate(tm);
    this.txNone.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
  }

  /** Job type for this event (most workers have exactly one). */
  protected abstract String jobType(DomainEvent event);

  protected abstract String requestTopic();

  protected abstract String completedTopic();

  /** Heavy work; runs outside any database transaction. */
  protected abstract Outcome<R> execute(JobContext ctx) throws Exception;

  /** Persists the result; runs in the same transaction as the job completion and event. */
  protected void commit(JobContext ctx, R result) {}

  /** Best-effort side effects after a successful commit (e.g. deleting staged objects). */
  protected void afterCommit(JobContext ctx, R result) {}

  @Override
  public Set<String> topics() {
    return Set.of(requestTopic());
  }

  @Override
  public final void handle(DomainEvent event) {
    String type = jobType(event);
    JobStore.Job job = jobs.find(event.versionId(), type);
    if (job == null || job.isTerminal()) {
      return;
    }
    Boolean claimed = txNew.execute(s -> jobs.markRunning(job.id()));
    if (!Boolean.TRUE.equals(claimed)) {
      return;
    }
    JobContext ctx = txNew.execute(s -> loadContext(event, jobs.get(job.id())));
    if (ctx == null) {
      txNew.executeWithoutResult(s -> jobs.finish(job.id(), "SKIPPED", Map.of("reason", "version no longer exists")));
      return;
    }
    Timer.Sample sample = Timer.start(meters);
    try {
      Outcome<R> outcome = txNone.execute(s -> {
        try {
          return execute(ctx);
        } catch (RuntimeException e) {
          throw e;
        } catch (Exception e) {
          throw new WorkerException(e);
        }
      });
      txNew.executeWithoutResult(s -> {
        if (!outcome.skipped()) {
          commit(ctx, outcome.value());
        }
        jobs.finish(job.id(), outcome.skipped() ? "SKIPPED" : "SUCCEEDED",
            outcome.skipped() ? Map.of("reason", outcome.skipReason()) : outcome.eventData());
        Map<String, Object> data = new HashMap<>(outcome.eventData() == null ? Map.of() : outcome.eventData());
        data.put("jobId", job.id().toString());
        data.put("jobType", type);
        outbox.publish(completedTopic(), ctx.tenantId(), ctx.documentId(), ctx.versionId(), data);
      });
      if (!outcome.skipped()) {
        try {
          afterCommit(ctx, outcome.value());
        } catch (RuntimeException e) {
          log.warn("afterCommit failed for job {}: {}", job.id(), e.getMessage());
        }
      }
      sample.stop(meters.timer("ecm.processing.duration", "job", type, "outcome", outcome.skipped() ? "skipped" : "success"));
    } catch (RuntimeException e) {
      Throwable cause = e instanceof WorkerException we ? we.getCause() : e;
      sample.stop(meters.timer("ecm.processing.duration", "job", type, "outcome", "error"));
      onFailure(event, job.id(), ctx, type, cause);
    }
  }

  private void onFailure(DomainEvent event, UUID jobId, JobContext ctx, String type, Throwable error) {
    JobStore.Job current = txNew.execute(s -> jobs.get(jobId));
    boolean dead = current == null || current.attempts() >= current.maxAttempts();
    String message = error.getClass().getSimpleName() + ": " + error.getMessage();
    log.warn("Job {} ({}) attempt {} failed: {}", jobId, type, current == null ? -1 : current.attempts(), message);
    txNew.executeWithoutResult(s -> {
      jobs.fail(jobId, message, dead);
      if (dead) {
        outbox.publish(Topics.PROCESSING_FAILED, ctx.tenantId(), ctx.documentId(), ctx.versionId(),
            Map.of("jobId", jobId.toString(), "jobType", type, "error", message));
      } else {
        long base = props.getProcessing().getRetryBaseDelay().toMillis();
        Duration delay = Duration.ofMillis(base * (1L << Math.min(current.attempts() - 1, 10)));
        outbox.publishDelayed(requestTopic(), ctx.tenantId(), ctx.documentId(), ctx.versionId(), event.data(), delay);
      }
    });
    meters.counter("ecm.processing.failures", "job", type, "dead", String.valueOf(dead)).increment();
  }

  private JobContext loadContext(DomainEvent event, JobStore.Job job) {
    return jdbc.query("SELECT v.version_number, v.storage_object_id, v.mime_type, v.size_bytes, v.original_filename, "
            + "o.bucket, o.object_key, d.content_category FROM document_versions v "
            + "JOIN storage_objects o ON o.id = v.storage_object_id JOIN documents d ON d.id = v.document_id "
            + "WHERE v.id = ? AND d.purged_at IS NULL",
        rs -> rs.next() ? new JobContext(event, job, job.tenantId(), job.documentId(), job.versionId(),
            rs.getInt("version_number"), rs.getObject("storage_object_id", UUID.class), rs.getString("bucket"),
            rs.getString("object_key"), rs.getString("mime_type"), rs.getString("content_category"),
            rs.getLong("size_bytes"), rs.getString("original_filename")) : null,
        job.versionId());
  }

  /** Wraps checked exceptions thrown by {@link #execute}. */
  static final class WorkerException extends RuntimeException {
    WorkerException(Throwable cause) {
      super(cause);
    }
  }
}

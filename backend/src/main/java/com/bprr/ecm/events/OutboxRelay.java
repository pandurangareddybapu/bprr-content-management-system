package com.bprr.ecm.events;

import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.common.tenant.TenantContext;
import com.bprr.ecm.common.util.Json;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Relays committed outbox rows to the event transport. Multiple instances can
 * run concurrently thanks to {@code FOR UPDATE SKIP LOCKED}.
 */
@Component
public class OutboxRelay {
  private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final EventPublisher publisher;
  private final EcmProperties props;

  public OutboxRelay(JdbcTemplate jdbc, TransactionTemplate tx, EventPublisher publisher, EcmProperties props) {
    this.jdbc = jdbc;
    this.tx = tx;
    this.publisher = publisher;
    this.props = props;
  }

  private record Row(UUID id, String payload, int attempts) {}

  @Scheduled(fixedDelayString = "${ecm.events.relay-interval-ms:500}")
  public void relay() {
    int processed;
    do {
      processed = TenantContext.callAsSystem(() -> tx.execute(s -> relayBatch()));
    } while (processed >= props.getEvents().getRelayBatchSize());
  }

  /** Relays one batch. Returns the number of rows handled. */
  public int relayBatch() {
    List<Row> rows = jdbc.query(
        "SELECT id, payload::text AS payload, attempts FROM outbox_events "
            + "WHERE published_at IS NULL AND available_at <= NOW() ORDER BY available_at, id LIMIT ? FOR UPDATE SKIP LOCKED",
        (rs, i) -> new Row(rs.getObject("id", UUID.class), rs.getString("payload"), rs.getInt("attempts")),
        props.getEvents().getRelayBatchSize());
    for (Row row : rows) {
      try {
        DomainEvent event = Json.read(row.payload(), DomainEvent.class);
        publisher.publish(event);
        jdbc.update("UPDATE outbox_events SET published_at = NOW(), attempts = attempts + 1 WHERE id = ?", row.id());
      } catch (Exception e) {
        long backoffSeconds = Math.min(300, (long) Math.pow(2, Math.min(row.attempts(), 8)));
        log.warn("Outbox publish failed for {} (attempt {}): {}", row.id(), row.attempts() + 1, e.getMessage());
        jdbc.update("UPDATE outbox_events SET attempts = attempts + 1, last_error = ?, available_at = ? WHERE id = ?",
            truncate(e.toString()), Timestamp.from(Instant.now().plusSeconds(backoffSeconds)), row.id());
      }
    }
    return rows.size();
  }

  /** Removes published rows older than the retention window. */
  @Scheduled(cron = "0 0 * * * *")
  public void purgePublished() {
    TenantContext.runAsSystem(() -> tx.executeWithoutResult(s -> {
      int n = jdbc.update("DELETE FROM outbox_events WHERE published_at < NOW() - INTERVAL '7 days'");
      jdbc.update("DELETE FROM processed_events WHERE processed_at < NOW() - INTERVAL '30 days'");
      if (n > 0) {
        log.info("Purged {} published outbox events", n);
      }
    }));
  }

  private static String truncate(String s) {
    return s.length() > 2000 ? s.substring(0, 2000) : s;
  }
}

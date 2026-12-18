package com.bprr.ecm.events;

import com.bprr.ecm.common.tenant.TenantContext;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Invokes handlers with tenant context and exactly-once side effects per
 * (consumer, eventId) via the {@code processed_events} table.
 */
@Component
public class EventDispatcher {
  private static final Logger log = LoggerFactory.getLogger(EventDispatcher.class);

  private final List<EventHandler> handlers;
  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final MeterRegistry meters;

  public EventDispatcher(List<EventHandler> handlers, JdbcTemplate jdbc, TransactionTemplate tx, MeterRegistry meters) {
    this.handlers = handlers;
    this.jdbc = jdbc;
    this.tx = tx;
    this.meters = meters;
  }

  public List<EventHandler> handlers() {
    return handlers;
  }

  public List<EventHandler> handlersFor(String topic) {
    return handlers.stream().filter(h -> h.topics().contains(topic)).toList();
  }

  /** Runs one handler for one event; throws if the handler fails so the transport can retry. */
  public void invoke(EventHandler handler, DomainEvent event) {
    MDC.put("eventId", event.eventId().toString());
    try {
      TenantContext.runAs(event.tenantId(), () -> tx.executeWithoutResult(s -> {
        int inserted = jdbc.update(
            "INSERT INTO processed_events (consumer, event_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
            handler.consumerName(), event.eventId());
        if (inserted == 0) {
          log.debug("Skipping duplicate event {} for {}", event.eventId(), handler.consumerName());
          return;
        }
        handler.handle(event);
      }));
      meters.counter("ecm.events.handled", "consumer", handler.consumerName(), "outcome", "success").increment();
    } catch (RuntimeException e) {
      meters.counter("ecm.events.handled", "consumer", handler.consumerName(), "outcome", "error").increment();
      throw e;
    } finally {
      MDC.remove("eventId");
    }
  }
}

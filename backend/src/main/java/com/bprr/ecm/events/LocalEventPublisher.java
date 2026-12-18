package com.bprr.ecm.events;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * In-process transport for single-node development and small pilots. Handlers
 * run asynchronously on a bounded worker pool; processing retries are driven by
 * {@code processing_jobs} and the delayed outbox.
 */
@Component
@ConditionalOnProperty(prefix = "ecm.events", name = "publisher", havingValue = "local", matchIfMissing = true)
public class LocalEventPublisher implements EventPublisher, AutoCloseable {
  private static final Logger log = LoggerFactory.getLogger(LocalEventPublisher.class);

  private final EventDispatcher dispatcher;
  private final ExecutorService pool = Executors.newFixedThreadPool(4, r -> {
    Thread t = new Thread(r, "ecm-event-worker");
    t.setDaemon(true);
    return t;
  });

  public LocalEventPublisher(EventDispatcher dispatcher) {
    this.dispatcher = dispatcher;
  }

  @Override
  public void publish(DomainEvent event) {
    for (EventHandler handler : dispatcher.handlersFor(event.type())) {
      pool.submit(() -> {
        try {
          dispatcher.invoke(handler, event);
        } catch (Exception e) {
          log.error("Handler {} failed for event {} ({})", handler.consumerName(), event.eventId(), event.type(), e);
        }
      });
    }
  }

  @Override
  public void close() {
    pool.shutdown();
  }
}

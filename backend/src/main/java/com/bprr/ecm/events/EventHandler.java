package com.bprr.ecm.events;

import java.util.Set;

/**
 * An idempotent event consumer. Each handler is its own consumer group, so
 * worker types scale and replay independently.
 */
public interface EventHandler {
  String consumerName();

  Set<String> topics();

  void handle(DomainEvent event);
}

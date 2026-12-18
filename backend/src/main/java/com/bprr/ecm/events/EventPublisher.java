package com.bprr.ecm.events;

/** Transport used by the outbox relay. */
public interface EventPublisher {
  void publish(DomainEvent event) throws Exception;
}

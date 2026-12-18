package com.bprr.ecm.events;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Event envelope. Carries identifiers and object references only; file
 * binaries are never placed on the event bus.
 */
public record DomainEvent(
    UUID eventId,
    String type,
    UUID tenantId,
    UUID documentId,
    UUID versionId,
    Instant eventTime,
    int schemaVersion,
    Map<String, Object> data) {

  public String str(String key) {
    Object v = data == null ? null : data.get(key);
    return v == null ? null : v.toString();
  }

  public UUID uuid(String key) {
    String v = str(key);
    return v == null ? null : UUID.fromString(v);
  }

  public boolean flag(String key) {
    return Boolean.parseBoolean(str(key));
  }
}

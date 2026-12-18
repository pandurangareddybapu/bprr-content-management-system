package com.bprr.ecm.events;

import com.bprr.ecm.common.util.Ids;
import com.bprr.ecm.common.util.Json;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Transactional outbox writer: events commit atomically with the state change that caused them. */
@Service
public class OutboxService {
  private final JdbcTemplate jdbc;

  public OutboxService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public DomainEvent publish(String topic, UUID tenantId, UUID documentId, UUID versionId, Map<String, Object> data) {
    return publishDelayed(topic, tenantId, documentId, versionId, data, Duration.ZERO);
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public DomainEvent publishDelayed(String topic, UUID tenantId, UUID documentId, UUID versionId,
                                    Map<String, Object> data, Duration delay) {
    DomainEvent event = new DomainEvent(Ids.newId(), topic, tenantId, documentId, versionId, Instant.now(), 1,
        data == null ? Map.of() : data);
    jdbc.update("INSERT INTO outbox_events (id, tenant_id, topic, event_key, payload, schema_version, available_at) "
            + "VALUES (?, ?, ?, ?, ?::jsonb, ?, ?)",
        event.eventId(), tenantId, topic, documentId == null ? null : documentId.toString(), Json.write(event),
        event.schemaVersion(), Timestamp.from(Instant.now().plus(delay)));
    return event;
  }
}

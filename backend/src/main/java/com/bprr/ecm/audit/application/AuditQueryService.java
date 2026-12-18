package com.bprr.ecm.audit.application;

import com.bprr.ecm.access.application.AccessService;
import com.bprr.ecm.access.domain.Permission;
import com.bprr.ecm.common.api.PageResponse;
import com.bprr.ecm.common.security.CurrentUser;
import com.bprr.ecm.common.security.Security;
import com.bprr.ecm.common.util.Cursor;
import com.bprr.ecm.common.util.Hashing;
import com.bprr.ecm.common.util.Json;
import com.bprr.ecm.content.application.DocumentService;
import com.bprr.ecm.content.domain.Document;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Audit trail queries and tamper-evident export (SHA-256 hash chain). */
@Service
public class AuditQueryService {

  public record AuditView(UUID id, Instant occurredAt, UUID actorId, String actorName, String action,
                          String resourceType, UUID resourceId, UUID documentId, String outcome,
                          Map<String, Object> details, String clientIp, String correlationId) {}

  public record Filter(UUID actorId, String action, String resourceType, UUID documentId, String outcome,
                       Instant from, Instant to) {}

  private final NamedParameterJdbcTemplate named;
  private final DocumentService documents;
  private final AccessService access;

  public AuditQueryService(NamedParameterJdbcTemplate named, DocumentService documents, AccessService access) {
    this.named = named;
    this.documents = documents;
    this.access = access;
  }

  @Transactional(readOnly = true)
  public PageResponse<AuditView> forDocument(UUID documentId, String cursor, Integer limit) {
    CurrentUser u = Security.current();
    Document d = documents.load(documentId, true);
    if (!u.hasPermission("AUDIT_READ")) {
      access.requireDocument(u, d, Permission.MANAGE, "DOCUMENT_AUDIT_READ");
    }
    return query(new Filter(null, null, null, documentId, null, null, null), cursor, limit);
  }

  @Transactional(readOnly = true)
  public PageResponse<AuditView> search(Filter f, String cursor, Integer limit) {
    Security.current().requirePermission("AUDIT_READ");
    return query(f, cursor, limit);
  }

  private PageResponse<AuditView> query(Filter f, String cursor, Integer requested) {
    int limit = Cursor.limit(requested, 50, 500);
    MapSqlParameterSource p = new MapSqlParameterSource("tenant", Security.current().requireTenant()).addValue("limit", limit + 1);
    StringBuilder where = where(f, p);
    List<String> c = Cursor.decode(cursor, 2);
    if (c != null) {
      where.append(" AND (occurred_at, id) < (:c1::timestamptz, :c2::uuid)");
      p.addValue("c1", c.get(0)).addValue("c2", c.get(1));
    }
    List<AuditView> rows = named.query("SELECT * FROM audit_events WHERE " + where
        + " ORDER BY occurred_at DESC, id DESC LIMIT :limit", p, this::map);
    String next = null;
    if (rows.size() > limit) {
      rows = rows.subList(0, limit);
      AuditView last = rows.get(limit - 1);
      next = Cursor.encode(last.occurredAt().toString(), last.id().toString());
    }
    return PageResponse.of(rows, next);
  }

  /**
   * Streams NDJSON in chronological order. Each line carries {@code prevHash} and
   * {@code hash = SHA-256(prevHash + canonicalJson)}; the final line holds the chain
   * digest, so any modification, insertion or deletion in an export is detectable.
   */
  @Transactional(readOnly = true)
  public void export(Filter f, OutputStream out) {
    Security.current().requirePermission("AUDIT_READ");
    MapSqlParameterSource p = new MapSqlParameterSource("tenant", Security.current().requireTenant());
    StringBuilder where = where(f, p);
    String[] prev = {"0".repeat(64)};
    long[] count = {0};
    named.query("SELECT * FROM audit_events WHERE " + where + " ORDER BY occurred_at, id", p, rs -> {
      AuditView v = map(rs, 0);
      String canonical = Json.write(v);
      String hash = Hashing.sha256Hex(prev[0] + canonical);
      Map<String, Object> line = new LinkedHashMap<>();
      line.put("event", v);
      line.put("prevHash", prev[0]);
      line.put("hash", hash);
      write(out, Json.write(line));
      prev[0] = hash;
      count[0]++;
    });
    write(out, Json.write(Map.of("chainDigest", prev[0], "events", count[0], "exportedAt", Instant.now().toString(),
        "algorithm", "SHA-256(prevHash + canonicalJson(event))")));
  }

  private static void write(OutputStream out, String line) {
    try {
      out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static StringBuilder where(Filter f, MapSqlParameterSource p) {
    StringBuilder w = new StringBuilder("tenant_id = :tenant");
    if (f.actorId() != null) {
      w.append(" AND actor_id = :actor");
      p.addValue("actor", f.actorId());
    }
    if (f.action() != null && !f.action().isBlank()) {
      w.append(" AND action = :action");
      p.addValue("action", f.action());
    }
    if (f.resourceType() != null && !f.resourceType().isBlank()) {
      w.append(" AND resource_type = :rtype");
      p.addValue("rtype", f.resourceType());
    }
    if (f.documentId() != null) {
      w.append(" AND document_id = :doc");
      p.addValue("doc", f.documentId());
    }
    if (f.outcome() != null && !f.outcome().isBlank()) {
      w.append(" AND outcome = :outcome");
      p.addValue("outcome", f.outcome());
    }
    if (f.from() != null) {
      w.append(" AND occurred_at >= :from");
      p.addValue("from", Timestamp.from(f.from()));
    }
    if (f.to() != null) {
      w.append(" AND occurred_at < :to");
      p.addValue("to", Timestamp.from(f.to()));
    }
    return w;
  }

  private AuditView map(ResultSet rs, int i) throws SQLException {
    return new AuditView(rs.getObject("id", UUID.class), rs.getTimestamp("occurred_at").toInstant(),
        rs.getObject("actor_id", UUID.class), rs.getString("actor_name"), rs.getString("action"),
        rs.getString("resource_type"), rs.getObject("resource_id", UUID.class), rs.getObject("document_id", UUID.class),
        rs.getString("outcome"), Json.readMap(rs.getString("details")), rs.getString("client_ip"),
        rs.getString("correlation_id"));
  }
}

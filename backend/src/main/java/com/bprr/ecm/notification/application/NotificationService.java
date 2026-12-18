package com.bprr.ecm.notification.application;

import com.bprr.ecm.common.api.PageResponse;
import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.common.security.CurrentUser;
import com.bprr.ecm.common.security.Security;
import com.bprr.ecm.common.util.Cursor;
import com.bprr.ecm.common.util.Ids;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** In-app notifications with optional e-mail delivery (when spring.mail.host is configured). */
@Service
public class NotificationService {
  private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

  public record NotificationView(UUID id, String type, String title, String body, String link, Instant createdAt,
                                 Instant readAt) {}

  private final JdbcTemplate jdbc;
  private final ObjectProvider<JavaMailSender> mail;
  private final EcmProperties props;

  public NotificationService(JdbcTemplate jdbc, ObjectProvider<JavaMailSender> mail, EcmProperties props) {
    this.jdbc = jdbc;
    this.mail = mail;
    this.props = props;
  }

  @Transactional
  public void notify(UUID tenantId, UUID userId, String type, String title, String body, String link) {
    jdbc.update("INSERT INTO notifications (id, tenant_id, user_id, type, title, body, link) VALUES (?, ?, ?, ?, ?, ?, ?)",
        Ids.newId(), tenantId, userId, type, truncate(title, 300), truncate(body, 2000), link);
    JavaMailSender sender = mail.getIfAvailable();
    if (sender != null) {
      String email = jdbc.query("SELECT email FROM users WHERE id = ?", rs -> rs.next() ? rs.getString(1) : null, userId);
      if (email != null && !email.isBlank()) {
        try {
          SimpleMailMessage m = new SimpleMailMessage();
          m.setTo(email);
          m.setSubject("[ECM] " + title);
          m.setText((body == null ? "" : body) + (link == null ? "" : "\n\n" + props.getWebBaseUrl() + link));
          sender.send(m);
        } catch (RuntimeException e) {
          log.warn("E-mail notification to user {} failed: {}", userId, e.getMessage());
        }
      }
    }
  }

  /** Notifies every active member holding a role or belonging to a department (workflow assignment). */
  @Transactional
  public void notifyPrincipal(UUID tenantId, String principalType, UUID principalId, String type, String title,
                              String body, String link) {
    List<UUID> users = switch (principalType) {
      case "USER" -> List.of(principalId);
      case "ROLE" -> jdbc.queryForList("SELECT mr.user_id FROM membership_roles mr JOIN tenant_memberships m "
          + "ON m.tenant_id = mr.tenant_id AND m.user_id = mr.user_id WHERE mr.tenant_id = ? AND mr.role_id = ? "
          + "AND m.status = 'ACTIVE'", UUID.class, tenantId, principalId);
      case "DEPARTMENT" -> jdbc.queryForList("SELECT user_id FROM tenant_memberships WHERE tenant_id = ? "
          + "AND department_id = ? AND status = 'ACTIVE'", UUID.class, tenantId, principalId);
      default -> List.of();
    };
    users.forEach(u -> notify(tenantId, u, type, title, body, link));
  }

  @Transactional(readOnly = true)
  public PageResponse<NotificationView> list(boolean unreadOnly, String cursor, Integer limit) {
    CurrentUser u = Security.current();
    int size = Cursor.limit(limit, 30, 100);
    List<String> c = Cursor.decode(cursor, 2);
    List<NotificationView> rows = jdbc.query("SELECT id, type, title, body, link, created_at, read_at FROM notifications "
            + "WHERE tenant_id = ? AND user_id = ? AND (? = FALSE OR read_at IS NULL) "
            + "AND (?::timestamptz IS NULL OR (created_at, id) < (?::timestamptz, ?::uuid)) "
            + "ORDER BY created_at DESC, id DESC LIMIT ?",
        (rs, i) -> new NotificationView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
            rs.getString(5), rs.getTimestamp(6).toInstant(),
            rs.getTimestamp(7) == null ? null : rs.getTimestamp(7).toInstant()),
        u.requireTenant(), u.userId(), unreadOnly, c == null ? null : c.get(0), c == null ? null : c.get(0),
        c == null ? null : c.get(1), size + 1);
    String next = null;
    if (rows.size() > size) {
      rows = rows.subList(0, size);
      NotificationView last = rows.get(size - 1);
      next = Cursor.encode(last.createdAt().toString(), last.id().toString());
    }
    return PageResponse.of(rows, next);
  }

  @Transactional(readOnly = true)
  public long unreadCount() {
    CurrentUser u = Security.current();
    Long n = jdbc.queryForObject("SELECT count(*) FROM notifications WHERE tenant_id = ? AND user_id = ? AND read_at IS NULL",
        Long.class, u.requireTenant(), u.userId());
    return n == null ? 0 : n;
  }

  @Transactional
  public void markRead(UUID id) {
    CurrentUser u = Security.current();
    jdbc.update("UPDATE notifications SET read_at = NOW() WHERE id = ? AND tenant_id = ? AND user_id = ? AND read_at IS NULL",
        id, u.requireTenant(), u.userId());
  }

  @Transactional
  public void markAllRead() {
    CurrentUser u = Security.current();
    jdbc.update("UPDATE notifications SET read_at = NOW() WHERE tenant_id = ? AND user_id = ? AND read_at IS NULL",
        u.requireTenant(), u.userId());
  }

  private static String truncate(String s, int max) {
    return s == null || s.length() <= max ? s : s.substring(0, max);
  }
}

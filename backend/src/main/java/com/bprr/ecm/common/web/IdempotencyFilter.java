package com.bprr.ecm.common.web;

import com.bprr.ecm.common.api.ApiError;
import com.bprr.ecm.common.security.CurrentUser;
import com.bprr.ecm.common.security.Security;
import com.bprr.ecm.common.util.Hashing;
import com.bprr.ecm.common.util.Json;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

/**
 * Implements {@code Idempotency-Key} for retried POST requests: the first
 * response is stored per (tenant, user, key) and replayed for identical retries;
 * reusing a key with a different payload is rejected with 422.
 */
public class IdempotencyFilter extends OncePerRequestFilter {
  public static final String HEADER = "Idempotency-Key";
  private static final int MAX_BODY = 1024 * 1024;

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;

  public IdempotencyFilter(JdbcTemplate jdbc, TransactionTemplate tx) {
    this.jdbc = jdbc;
    this.tx = tx;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return !"POST".equals(request.getMethod()) || request.getHeader(HEADER) == null
        || !request.getRequestURI().startsWith("/api/");
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    CurrentUser user = Security.currentOrNull();
    String key = request.getHeader(HEADER);
    if (user == null || user.tenantId() == null || key.isBlank() || key.length() > 200) {
      chain.doFilter(request, response);
      return;
    }
    byte[] body = request.getInputStream().readNBytes(MAX_BODY + 1);
    if (body.length > MAX_BODY) {
      error(response, request, 413, "PAYLOAD_TOO_LARGE", "Idempotent request body too large");
      return;
    }
    String hash = Hashing.sha256Hex(request.getMethod() + " " + request.getRequestURI() + "?" + request.getQueryString()
        + "\n" + new String(body, StandardCharsets.UTF_8));
    Integer inserted = tx.execute(s -> jdbc.update("INSERT INTO idempotency_keys (tenant_id, user_id, idem_key, request_hash, status) "
        + "VALUES (?, ?, ?, ?, 'IN_PROGRESS') ON CONFLICT DO NOTHING", user.tenantId(), user.userId(), key, hash));
    if (inserted == null || inserted == 0) {
      List<Map<String, Object>> rows = jdbc.queryForList("SELECT request_hash, status, response_status, response_body, "
          + "response_type FROM idempotency_keys WHERE tenant_id = ? AND user_id = ? AND idem_key = ?",
          user.tenantId(), user.userId(), key);
      if (rows.isEmpty()) {
        error(response, request, 409, "IDEMPOTENCY_CONFLICT", "Concurrent request with the same Idempotency-Key");
        return;
      }
      Map<String, Object> row = rows.get(0);
      if (!hash.equals(row.get("request_hash"))) {
        error(response, request, 422, "IDEMPOTENCY_KEY_REUSED", "Idempotency-Key was used with a different request");
        return;
      }
      if (!"COMPLETED".equals(row.get("status"))) {
        error(response, request, 409, "IDEMPOTENCY_IN_PROGRESS", "The original request is still being processed");
        return;
      }
      response.setStatus((Integer) row.get("response_status"));
      response.setHeader("Idempotent-Replayed", "true");
      if (row.get("response_type") != null) {
        response.setContentType((String) row.get("response_type"));
      }
      if (row.get("response_body") != null) {
        response.getOutputStream().write(((String) row.get("response_body")).getBytes(StandardCharsets.UTF_8));
      }
      return;
    }
    ContentCachingResponseWrapper wrapped = new ContentCachingResponseWrapper(response);
    boolean stored = false;
    try {
      chain.doFilter(new CachedBodyRequest(request, body), wrapped);
      int status = wrapped.getStatus();
      if (status < 500) {
        String responseBody = new String(wrapped.getContentAsByteArray(), StandardCharsets.UTF_8);
        tx.executeWithoutResult(s -> jdbc.update("UPDATE idempotency_keys SET status = 'COMPLETED', response_status = ?, "
                + "response_body = ?, response_type = ? WHERE tenant_id = ? AND user_id = ? AND idem_key = ?",
            status, responseBody, wrapped.getContentType(), user.tenantId(), user.userId(), key));
        stored = true;
      }
    } finally {
      if (!stored) {
        tx.executeWithoutResult(s -> jdbc.update("DELETE FROM idempotency_keys WHERE tenant_id = ? AND user_id = ? AND idem_key = ?",
            user.tenantId(), user.userId(), key));
      }
      wrapped.copyBodyToResponse();
    }
  }

  private static void error(HttpServletResponse response, HttpServletRequest request, int status, String code, String msg)
      throws IOException {
    response.setStatus(status);
    response.setContentType("application/json");
    response.getWriter().write(Json.write(new ApiError(status, code, msg, MDC.get(CorrelationIdFilter.MDC_KEY),
        request.getRequestURI(), Instant.now(), Map.of())));
  }

  /** Replays a pre-read request body. */
  static final class CachedBodyRequest extends HttpServletRequestWrapper {
    private final byte[] body;

    CachedBodyRequest(HttpServletRequest request, byte[] body) {
      super(request);
      this.body = body;
    }

    @Override
    public ServletInputStream getInputStream() {
      ByteArrayInputStream in = new ByteArrayInputStream(body);
      return new ServletInputStream() {
        @Override public boolean isFinished() { return in.available() == 0; }
        @Override public boolean isReady() { return true; }
        @Override public void setReadListener(ReadListener listener) { }
        @Override public int read() { return in.read(); }
        @Override public int read(byte[] b, int off, int len) { return in.read(b, off, len); }
      };
    }

    @Override
    public BufferedReader getReader() {
      return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
    }
  }
}

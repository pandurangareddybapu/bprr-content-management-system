package com.bprr.ecm.access.application;

import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.common.util.Json;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Calls OPA's Data API ({@code POST {opaUrl}} with {"input": ...}). When no URL is
 * configured every request is allowed (built-in checks remain authoritative).
 */
@Component
public class OpaPolicyClient implements PolicyDecisionPort {
  private static final Logger log = LoggerFactory.getLogger(OpaPolicyClient.class);
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
  private final EcmProperties props;

  public OpaPolicyClient(EcmProperties props) {
    this.props = props;
  }

  @Override
  @CircuitBreaker(name = "opa", fallbackMethod = "fallback")
  public boolean allow(String action, Map<String, Object> input) {
    String url = props.getPolicy().getOpaUrl();
    if (url == null || url.isBlank()) {
      return true;
    }
    Map<String, Object> in = new HashMap<>(input);
    in.put("action", action);
    try {
      HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(2))
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString(Json.write(Map.of("input", in)))).build();
      HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
      if (resp.statusCode() != 200) {
        throw new IllegalStateException("OPA returned " + resp.statusCode());
      }
      Object result = Json.readMap(resp.body()).get("result");
      if (result instanceof Map<?, ?> m) {
        result = m.get("allow");
      }
      return Boolean.TRUE.equals(result);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    } catch (Exception e) {
      throw new IllegalStateException("OPA evaluation failed", e);
    }
  }

  @SuppressWarnings("unused")
  private boolean fallback(String action, Map<String, Object> input, Throwable t) {
    log.warn("OPA unavailable ({}); failClosed={}", t.getMessage(), props.getPolicy().isFailClosed());
    return !props.getPolicy().isFailClosed();
  }
}

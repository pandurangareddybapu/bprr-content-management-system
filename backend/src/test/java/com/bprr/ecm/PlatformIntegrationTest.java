package com.bprr.ecm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.bprr.ecm.common.util.Json;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestTemplate;

/** End-to-end API behaviour: authorization, uploads, processing, search, isolation and governance. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PlatformIntegrationTest extends IntegrationTestBase {

  @Autowired TestRestTemplate http;
  @Autowired JdbcTemplate jdbc;
  @Autowired org.springframework.transaction.support.TransactionTemplate tx;

  String alice;
  String carol;
  String erin;
  String admin;
  String bob;
  String documentId;
  final RestTemplate raw = new RestTemplate();

  @BeforeAll
  void login() {
    alice = token("alice", "Passw0rd!");
    carol = token("carol", "Passw0rd!");
    erin = token("erin", "Passw0rd!");
    bob = token("bob", "Passw0rd!");
    admin = token("admin", "admin123");
  }

  @Test
  @Order(1)
  void rowLevelSecurityHidesRowsWithoutTenantContext() {
    // A statement outside an application transaction has no tenant context: RLS returns nothing.
    Integer visible = jdbc.queryForObject("SELECT count(*) FROM documents", Integer.class);
    assertThat(visible).isZero();
  }

  @Test
  @Order(2)
  void folderListingIsTrimmedByAcl() {
    Map<?, ?> root = get("/api/v1/folders/root/children", alice).getBody();
    List<Object> names = ((List<?>) root.get("folders")).stream().map(f -> (Object) ((Map<?, ?>) f).get("name")).toList();
    assertThat(names).contains((Object) "Finance", "Company").doesNotContain((Object) "Legal", "Engineering");
  }

  @Test
  @Order(3)
  void directUploadIsScannedExtractedAndIndexed() throws Exception {
    Map<?, ?> root = get("/api/v1/folders/root/children", alice).getBody();
    Object financeId = ((List<?>) root.get("folders")).stream().map(f -> (Map<?, ?>) f)
        .filter(f -> "Finance".equals(f.get("name"))).findFirst().orElseThrow().get("id");
    byte[] content = "Integration test ledger: zebracorn revenue is 42 million.".getBytes(StandardCharsets.UTF_8);
    String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    Map<?, ?> upload = (Map<?, ?>) post("/api/v1/uploads", alice, Map.of("folderId", financeId, "fileName", "ledger.txt",
        "mimeType", "text/plain", "sizeBytes", content.length, "checksumSha256", sha)).getBody();
    List<?> parts = (List<?>) post("/api/v1/uploads/" + upload.get("uploadId") + "/parts", alice, Map.of()).getBody();
    String url = (String) ((Map<?, ?>) parts.get(0)).get("url");
    ResponseEntity<Void> put = raw.exchange(java.net.URI.create(url), HttpMethod.PUT, new HttpEntity<>(content), Void.class);
    assertThat(put.getStatusCode().is2xxSuccessful()).isTrue();
    Map<?, ?> done = (Map<?, ?>) post("/api/v1/uploads/" + upload.get("uploadId") + "/complete", alice, Map.of()).getBody();
    documentId = (String) done.get("documentId");

    await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
      Map<?, ?> d = get("/api/v1/documents/" + documentId, alice).getBody();
      assertThat(((Map<?, ?>) d.get("currentVersion")).get("processingStatus")).isEqualTo("READY");
    });
    await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
      Map<?, ?> res = (Map<?, ?>) post("/api/v1/search/content", alice, Map.of("query", "zebracorn")).getBody();
      assertThat((List<?>) res.get("items")).hasSize(1);
    });
  }

  @Test
  @Order(3)
  void imagesGetThumbnails() throws Exception {
    java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(400, 300, java.awt.image.BufferedImage.TYPE_INT_RGB);
    java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
    javax.imageio.ImageIO.write(img, "png", png);
    byte[] content = png.toByteArray();
    Map<?, ?> upload = (Map<?, ?>) post("/api/v1/uploads", alice, Map.of("fileName", "pixel.png", "mimeType", "image/png",
        "sizeBytes", content.length)).getBody();
    List<?> parts = (List<?>) post("/api/v1/uploads/" + upload.get("uploadId") + "/parts", alice, Map.of()).getBody();
    raw.exchange(java.net.URI.create((String) ((Map<?, ?>) parts.get(0)).get("url")), HttpMethod.PUT, new HttpEntity<>(content), Void.class);
    Map<?, ?> done = (Map<?, ?>) post("/api/v1/uploads/" + upload.get("uploadId") + "/complete", alice, Map.of()).getBody();
    String imageId = (String) done.get("documentId");
    await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
        assertThat(get("/api/v1/documents/" + imageId + "/thumbnail", alice).getStatusCode().value()).isEqualTo(200));
  }

  @Test
  @Order(4)
  void unauthorizedUsersCannotSeeTheDocument() {
    assertThat(get("/api/v1/documents/" + documentId, carol).getStatusCode().value()).isEqualTo(404);
    Map<?, ?> res = (Map<?, ?>) post("/api/v1/search/content", carol, Map.of("query", "zebracorn")).getBody();
    assertThat((List<?>) res.get("items")).isEmpty();
    assertThat(get("/api/v1/documents/" + documentId + "/download", carol).getStatusCode().value()).isEqualTo(404);
  }

  @Test
  @Order(5)
  void tenantsAreIsolated() {
    assertThat(get("/api/v1/documents/" + documentId, erin).getStatusCode().value()).isEqualTo(404);
    HttpHeaders h = headers(erin);
    String acme = jdbc.queryForObject("SELECT id::text FROM tenants WHERE slug = 'acme'", String.class);
    h.set("X-Tenant-ID", acme);
    ResponseEntity<Map> r = http.exchange("/api/v1/documents/" + documentId, HttpMethod.GET, new HttpEntity<>(h), Map.class);
    assertThat(r.getStatusCode().value()).isEqualTo(403);
    Map<?, ?> res = (Map<?, ?>) post("/api/v1/search/content", admin, Map.of("query", "Globex roadmap")).getBody();
    assertThat((List<?>) res.get("items")).isEmpty();
  }

  @Test
  @Order(6)
  void sharingGrantsAccess() {
    String carolId = jdbc.queryForObject("SELECT id::text FROM users WHERE username = 'carol'", String.class);
    assertThat(post("/api/v1/documents/" + documentId + "/shares", alice,
        Map.of("type", "USER", "userId", carolId, "permission", "READ")).getStatusCode().value()).isEqualTo(201);
    assertThat(get("/api/v1/documents/" + documentId, carol).getStatusCode().value()).isEqualTo(200);
    assertThat(post("/api/v1/documents/" + documentId + "/shares", alice, Map.of("type", "LINK"))
        .getStatusCode().value()).isEqualTo(403);
  }

  @Test
  @Order(7)
  void legalHoldBlocksDeletion() {
    Map<?, ?> hold = (Map<?, ?>) post("/api/v1/legal-holds", bob, Map.of("name", "IT hold")).getBody();
    post("/api/v1/legal-holds/" + hold.get("id") + "/documents", bob, Map.of("documentIds", List.of(documentId)));
    ResponseEntity<Map> del = http.exchange("/api/v1/documents/" + documentId, HttpMethod.DELETE,
        new HttpEntity<>(headers(alice)), Map.class);
    assertThat(del.getStatusCode().value()).isEqualTo(423);
    post("/api/v1/legal-holds/" + hold.get("id") + "/release", bob, Map.of());
    del = http.exchange("/api/v1/documents/" + documentId, HttpMethod.DELETE, new HttpEntity<>(headers(alice)), Map.class);
    assertThat(del.getStatusCode().value()).isEqualTo(204);
  }

  @Test
  @Order(8)
  void auditTrailIsAppendOnly() {
    Integer events = jdbc.queryForObject("SELECT count(*) FROM audit_events", Integer.class);
    assertThat(events).isZero(); // RLS: no tenant context outside the application
    Integer inSystemContext = com.bprr.ecm.common.tenant.TenantContext.callAsSystem(() ->
        tx.execute(s -> jdbc.queryForObject("SELECT count(*) FROM audit_events", Integer.class)));
    assertThat(inSystemContext).isPositive();
    com.bprr.ecm.common.tenant.TenantContext.runAsSystem(() ->
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                tx.executeWithoutResult(s -> jdbc.update("UPDATE audit_events SET action = 'TAMPERED'")))
            .hasStackTraceContaining("append-only"));
  }

  // ------------------------------------------------------------------ helpers

  private String token(String user, String password) {
    Map<?, ?> r = http.postForObject("/api/v1/auth/login", Map.of("username", user, "password", password), Map.class);
    return (String) r.get("accessToken");
  }

  private HttpHeaders headers(String token) {
    HttpHeaders h = new HttpHeaders();
    h.setBearerAuth(token);
    h.setContentType(MediaType.APPLICATION_JSON);
    return h;
  }

  @SuppressWarnings("rawtypes")
  private ResponseEntity<Map> get(String path, String token) {
    return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(token)), Map.class);
  }

  private ResponseEntity<Object> post(String path, String token, Object body) {
    return http.exchange(path, HttpMethod.POST, new HttpEntity<>(Json.write(body), headers(token)), Object.class);
  }
}

package com.bprr.ecm;

import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Boots the full application against PostgreSQL. Uses Testcontainers by default;
 * set {@code ECM_TEST_DB_URL}/{@code ECM_TEST_DB_USER}/{@code ECM_TEST_DB_PASSWORD}
 * to run against an existing (empty, non-superuser-owned) database instead.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
public abstract class IntegrationTestBase {

  private static final String EXTERNAL_URL = System.getenv("ECM_TEST_DB_URL");
  static PostgreSQLContainer<?> postgres;

  static {
    if (EXTERNAL_URL == null) {
      postgres = new PostgreSQLContainer<>(System.getProperty("ecm.test.postgres-image", "postgres:16-alpine"));
      postgres.start();
    }
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) throws Exception {
    if (EXTERNAL_URL != null) {
      r.add("spring.datasource.url", () -> EXTERNAL_URL);
      r.add("spring.datasource.username", () -> System.getenv().getOrDefault("ECM_TEST_DB_USER", "ecm"));
      r.add("spring.datasource.password", () -> System.getenv().getOrDefault("ECM_TEST_DB_PASSWORD", "ecm"));
    } else {
      // The container's default user is a superuser, which bypasses row-level security;
      // FORCE RLS still applies to table owners but not to superusers, so use a dedicated role.
      postgres.execInContainer("psql", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName(), "-c",
          "DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ecm_it') THEN "
              + "CREATE ROLE ecm_it LOGIN PASSWORD 'ecm_it'; END IF; END $$; "
              + "GRANT ALL ON SCHEMA public TO ecm_it; ALTER DATABASE " + postgres.getDatabaseName() + " OWNER TO ecm_it;");
      r.add("spring.datasource.url", postgres::getJdbcUrl);
      r.add("spring.datasource.username", () -> "ecm_it");
      r.add("spring.datasource.password", () -> "ecm_it");
    }
    int port;
    try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
      port = socket.getLocalPort();
    }
    r.add("server.port", () -> port);
    r.add("ecm.public-base-url", () -> "http://localhost:" + port);
    Path objects = Files.createTempDirectory("ecm-it-objects");
    r.add("ecm.storage.local-root", objects::toString);
    r.add("ecm.seed.enabled", () -> "true");
    r.add("ecm.processing.retry-base-delay", () -> "200ms");
    r.add("ecm.events.relay-interval-ms", () -> "100");
  }
}

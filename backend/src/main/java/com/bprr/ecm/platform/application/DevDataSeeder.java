package com.bprr.ecm.platform.application;

import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.common.tenant.TenantContext;
import com.bprr.ecm.common.util.Ids;
import com.bprr.ecm.common.util.Json;
import com.bprr.ecm.content.domain.Document;
import com.bprr.ecm.content.domain.DocumentVersion;
import com.bprr.ecm.content.domain.Folder;
import com.bprr.ecm.content.infrastructure.DocumentRepository;
import com.bprr.ecm.content.infrastructure.DocumentVersionRepository;
import com.bprr.ecm.content.infrastructure.FolderRepository;
import com.bprr.ecm.events.OutboxService;
import com.bprr.ecm.events.Topics;
import com.bprr.ecm.platform.domain.Tenant;
import com.bprr.ecm.platform.domain.User;
import com.bprr.ecm.platform.infrastructure.TenantRepository;
import com.bprr.ecm.platform.infrastructure.UserRepository;
import com.bprr.ecm.storage.application.StorageService;
import com.bprr.ecm.storage.domain.StorageObject;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Seeds a demonstration dataset on an empty database ({@code ecm.seed.enabled}):
 * two tenants, departments, users with different roles, a folder tree with
 * ACLs, a metadata schema, retention policies, a workflow and sample documents.
 */
@Component
public class DevDataSeeder implements ApplicationRunner {
  private static final Logger log = LoggerFactory.getLogger(DevDataSeeder.class);
  public static final String DEMO_PASSWORD = "Passw0rd!";

  private final EcmProperties props;
  private final TenantRepository tenants;
  private final UserRepository users;
  private final FolderRepository folders;
  private final DocumentRepository documents;
  private final DocumentVersionRepository versions;
  private final DirectoryService directory;
  private final StorageService storage;
  private final OutboxService outbox;
  private final PasswordEncoder encoder;
  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;

  public DevDataSeeder(EcmProperties props, TenantRepository tenants, UserRepository users, FolderRepository folders,
                       DocumentRepository documents, DocumentVersionRepository versions, DirectoryService directory,
                       StorageService storage, OutboxService outbox, PasswordEncoder encoder, JdbcTemplate jdbc,
                       TransactionTemplate tx) {
    this.props = props;
    this.tenants = tenants;
    this.users = users;
    this.folders = folders;
    this.documents = documents;
    this.versions = versions;
    this.directory = directory;
    this.storage = storage;
    this.outbox = outbox;
    this.encoder = encoder;
    this.jdbc = jdbc;
    this.tx = tx;
  }

  @Override
  public void run(ApplicationArguments args) {
    if (!props.getSeed().isEnabled()) {
      return;
    }
    Boolean empty = TenantContext.callAsSystem(() -> tx.execute(s -> users.count() == 0));
    if (!Boolean.TRUE.equals(empty)) {
      return;
    }
    log.info("Seeding demonstration data (ecm.seed.enabled=true)");
    TenantContext.runAsSystem(() -> tx.executeWithoutResult(s -> seed()));
    log.info("Demo users: admin/{} (platform+tenant admin); alice, bob, carol, dave, erin / {}",
        props.getSeed().getAdminPassword(), DEMO_PASSWORD);
  }

  private void seed() {
    User admin = user("admin", "Platform Administrator", "admin@acme.example", props.getSeed().getAdminPassword());
    admin.setPlatformAdmin(true);
    User alice = user("alice", "Alice Finance", "alice@acme.example", DEMO_PASSWORD);
    User bob = user("bob", "Bob Legal", "bob@acme.example", DEMO_PASSWORD);
    User carol = user("carol", "Carol Engineering", "carol@acme.example", DEMO_PASSWORD);
    User dave = user("dave", "Dave HR", "dave@acme.example", DEMO_PASSWORD);
    User erin = user("erin", "Erin Globex", "erin@globex.example", DEMO_PASSWORD);
    users.flush();

    Tenant acme = tenants.saveAndFlush(new Tenant(Ids.newId(), "Acme Corporation", "acme", 500L * 1024 * 1024 * 1024));
    Map<String, UUID> roles = directory.createDefaultRoles(acme.getId());
    Map<String, UUID> depts = new LinkedHashMap<>();
    for (String d : List.of("Finance", "Legal", "Engineering", "Human Resources", "Marketing")) {
      UUID id = Ids.newId();
      jdbc.update("INSERT INTO departments (id, tenant_id, name) VALUES (?, ?, ?)", id, acme.getId(), d);
      depts.put(d, id);
    }
    directory.addMembership(acme.getId(), admin.getId(), null, List.of(roles.get("Tenant Administrator")));
    directory.addMembership(acme.getId(), alice.getId(), depts.get("Finance"),
        List.of(roles.get("Contributor"), roles.get("Workflow Manager")));
    directory.addMembership(acme.getId(), bob.getId(), depts.get("Legal"),
        List.of(roles.get("Contributor"), roles.get("Records Manager")));
    directory.addMembership(acme.getId(), carol.getId(), depts.get("Engineering"), List.of(roles.get("Contributor")));
    directory.addMembership(acme.getId(), dave.getId(), depts.get("Human Resources"), List.of(roles.get("Reader")));

    Folder company = folder(acme.getId(), null, "Company", admin.getId(), null);
    acl(acme.getId(), "FOLDER", company.getId(), "TENANT", acme.getId(), "READ", admin.getId());
    Folder policies = folder(acme.getId(), company, "Policies", admin.getId(), null);
    Folder finance = folder(acme.getId(), null, "Finance", alice.getId(), depts.get("Finance"));
    acl(acme.getId(), "FOLDER", finance.getId(), "DEPARTMENT", depts.get("Finance"), "WRITE", admin.getId());
    Folder invoices = folder(acme.getId(), finance, "Invoices", alice.getId(), depts.get("Finance"));
    Folder legal = folder(acme.getId(), null, "Legal", bob.getId(), depts.get("Legal"));
    acl(acme.getId(), "FOLDER", legal.getId(), "DEPARTMENT", depts.get("Legal"), "WRITE", admin.getId());
    Folder contracts = folder(acme.getId(), legal, "Contracts", bob.getId(), depts.get("Legal"));
    Folder eng = folder(acme.getId(), null, "Engineering", carol.getId(), depts.get("Engineering"));
    acl(acme.getId(), "FOLDER", eng.getId(), "DEPARTMENT", depts.get("Engineering"), "WRITE", admin.getId());
    Folder media = folder(acme.getId(), company, "Brand & Media", admin.getId(), depts.get("Marketing"));
    acl(acme.getId(), "FOLDER", media.getId(), "DEPARTMENT", depts.get("Marketing"), "WRITE", admin.getId());

    jdbc.update("INSERT INTO metadata_schemas (id, tenant_id, name, description, fields) VALUES (?, ?, ?, ?, ?::jsonb)",
        Ids.newId(), acme.getId(), "Contract", "Commercial agreements", Json.write(List.of(
            Map.of("key", "counterparty", "label", "Counterparty", "type", "text", "required", true),
            Map.of("key", "contractValue", "label", "Contract value", "type", "number", "required", false),
            Map.of("key", "effectiveDate", "label", "Effective date", "type", "date", "required", false),
            Map.of("key", "contractType", "label", "Type", "type", "select", "required", true,
                "options", List.of("NDA", "MSA", "SOW", "Purchase", "Employment")))));
    jdbc.update("INSERT INTO metadata_schemas (id, tenant_id, name, description, fields) VALUES (?, ?, ?, ?, ?::jsonb)",
        Ids.newId(), acme.getId(), "Invoice", "Accounts payable invoices", Json.write(List.of(
            Map.of("key", "vendor", "label", "Vendor", "type", "text", "required", true),
            Map.of("key", "amount", "label", "Amount", "type", "number", "required", true),
            Map.of("key", "invoiceDate", "label", "Invoice date", "type", "date", "required", false),
            Map.of("key", "paid", "label", "Paid", "type", "boolean", "required", false))));
    jdbc.update("INSERT INTO retention_policies (id, tenant_id, name, description, retention_days, trigger_event, disposition, created_by) "
        + "VALUES (?, ?, 'Financial records (7 years)', 'Statutory retention for accounting records', 2555, 'CREATED', 'DELETE', ?)",
        Ids.newId(), acme.getId(), admin.getId());
    jdbc.update("INSERT INTO retention_policies (id, tenant_id, name, description, retention_days, trigger_event, disposition, created_by) "
        + "VALUES (?, ?, 'Contracts (10 years after change)', 'Archive contracts after the retention period', 3650, 'MODIFIED', 'ARCHIVE', ?)",
        Ids.newId(), acme.getId(), admin.getId());
    jdbc.update("INSERT INTO workflow_definitions (id, tenant_id, name, description, steps, created_by) VALUES (?, ?, ?, ?, ?::jsonb, ?)",
        Ids.newId(), acme.getId(), "Legal and management approval", "Legal review followed by administrator sign-off",
        Json.write(List.of(
            Map.of("name", "Legal review", "assigneeType", "DEPARTMENT", "assigneeId", depts.get("Legal"), "dueDays", 3),
            Map.of("name", "Management sign-off", "assigneeType", "ROLE", "assigneeId", roles.get("Tenant Administrator"),
                "dueDays", 2))),
        admin.getId());
    jdbc.update("INSERT INTO workflow_definitions (id, tenant_id, name, description, steps, created_by) VALUES (?, ?, ?, ?, ?::jsonb, ?)",
        Ids.newId(), acme.getId(), "Finance approval", "Single-step approval by the Finance department",
        Json.write(List.of(Map.of("name", "Finance approval", "assigneeType", "DEPARTMENT", "assigneeId", depts.get("Finance")))),
        admin.getId());

    sample(acme.getId(), policies, admin, "Information Security Policy.txt", "text/plain",
        "Acme Corporation Information Security Policy\n\nAll employees must protect confidential information. "
            + "Passwords must be at least twelve characters. Report incidents to security@acme.example within 24 hours. "
            + "Data classification levels: Public, Internal, Confidential, Restricted.", List.of("policy", "security"));
    sample(acme.getId(), policies, admin, "Travel and Expenses Policy.md", "text/markdown",
        "# Travel and Expenses\n\nEconomy class for flights under six hours. Hotel limit 180 EUR per night. "
            + "Submit receipts within 30 days through the finance portal.", List.of("policy", "finance"));
    sample(acme.getId(), invoices, alice, "Invoice-2026-0042 Contoso.csv", "text/csv",
        "invoice,vendor,amount,currency\n2026-0042,Contoso Ltd,12500.00,EUR\n", List.of("invoice", "contoso"));
    sample(acme.getId(), contracts, bob, "Master Services Agreement - Fabrikam.txt", "text/plain",
        "MASTER SERVICES AGREEMENT between Acme Corporation and Fabrikam Inc. Term: 36 months. "
            + "Governing law: Germany. Liability cap: 2,000,000 EUR. Confidentiality obligations survive termination.",
        List.of("contract", "fabrikam"));
    sample(acme.getId(), eng, carol, "Architecture Decision Record 001.md", "text/markdown",
        "# ADR 001: Use PostgreSQL as source of truth\n\nOpenSearch is a rebuildable projection. "
            + "Kafka carries events, never binaries. Ceph RGW stores objects via the S3 API.", List.of("adr", "architecture"));

    // Second tenant to demonstrate isolation.
    Tenant globex = tenants.saveAndFlush(new Tenant(Ids.newId(), "Globex Industries", "globex", 100L * 1024 * 1024 * 1024));
    Map<String, UUID> gRoles = directory.createDefaultRoles(globex.getId());
    directory.addMembership(globex.getId(), erin.getId(), null, List.of(gRoles.get("Tenant Administrator")));
    directory.addMembership(globex.getId(), admin.getId(), null, List.of(gRoles.get("Tenant Administrator")));
    Folder gRoot = folder(globex.getId(), null, "Globex Shared", erin.getId(), null);
    acl(globex.getId(), "FOLDER", gRoot.getId(), "TENANT", globex.getId(), "READ", erin.getId());
    sample(globex.getId(), gRoot, erin, "Globex Confidential Roadmap.txt", "text/plain",
        "Globex confidential product roadmap. This must never be visible to Acme users.", List.of("roadmap"));
  }

  private User user(String username, String name, String email, String password) {
    User u = new User(Ids.newId(), username, email, name);
    u.setPasswordHash(encoder.encode(password));
    return users.save(u);
  }

  private Folder folder(UUID tenantId, Folder parent, String name, UUID owner, UUID dept) {
    return folders.saveAndFlush(new Folder(Ids.newId(), tenantId, parent, name, owner, dept));
  }

  private void acl(UUID tenantId, String type, UUID resource, String principalType, UUID principal, String perm, UUID by) {
    jdbc.update("INSERT INTO acl_entries (id, tenant_id, resource_type, resource_id, principal_type, principal_id, permission, created_by) "
        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)", Ids.newId(), tenantId, type, resource, principalType, principal, perm, by);
  }

  private void sample(UUID tenantId, Folder folder, User owner, String name, String mime, String content, List<String> tags) {
    byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
    UUID docId = Ids.newId();
    UUID uploadId = Ids.newId();
    String key = storage.key(tenantId, "document", docId, uploadId, "original");
    storage.port().put(storage.bucket(StorageService.Area.STAGING), key, new ByteArrayInputStream(bytes), bytes.length, mime);
    StorageObject o = storage.register(tenantId, StorageService.Area.STAGING, key, bytes.length, mime, StorageObject.QUARANTINED);
    UUID dept = jdbc.query("SELECT department_id FROM tenant_memberships WHERE tenant_id = ? AND user_id = ?",
        rs -> rs.next() ? rs.getObject(1, UUID.class) : null, tenantId, owner.getId());
    Document d = documents.saveAndFlush(new Document(docId, tenantId, folder, name, mime, owner.getId(), dept));
    DocumentVersion v = versions.saveAndFlush(new DocumentVersion(Ids.newId(), tenantId, docId, 1, o.getId(), bytes.length,
        mime, name, "Initial version", owner.getId()));
    for (String tag : tags) {
      UUID tagId = jdbc.query("SELECT id FROM tags WHERE tenant_id = ? AND lower(name) = lower(?)",
          rs -> rs.next() ? rs.getObject(1, UUID.class) : null, tenantId, tag);
      if (tagId == null) {
        tagId = Ids.newId();
        jdbc.update("INSERT INTO tags (id, tenant_id, name) VALUES (?, ?, ?)", tagId, tenantId, tag);
      }
      jdbc.update("INSERT INTO document_tag_mapping (tenant_id, document_id, tag_id) VALUES (?, ?, ?)", tenantId, docId, tagId);
    }
    outbox.publish(Topics.UPLOAD_COMPLETED, tenantId, d.getId(), v.getId(), Map.of("storageObjectId", o.getId().toString(),
        "declaredChecksum", "", "newDocument", true, "uploadedBy", owner.getId().toString()));
  }
}

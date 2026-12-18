package com.bprr.ecm.content.application;

import com.bprr.ecm.audit.application.AuditService;
import com.bprr.ecm.common.api.ApiException;
import com.bprr.ecm.common.security.CurrentUser;
import com.bprr.ecm.common.security.Security;
import com.bprr.ecm.common.util.Ids;
import com.bprr.ecm.common.util.Json;
import com.fasterxml.jackson.core.type.TypeReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Metadata schemas (custom JSONB fields with validation) and tenant tags. */
@Service
public class MetadataService {

  public record FieldDef(String key, String label, String type, boolean required, List<String> options) {}
  public record SchemaView(UUID id, String name, String description, List<FieldDef> fields) {}
  public record TagView(UUID id, String name, long count) {}

  private static final Pattern KEY = Pattern.compile("[a-zA-Z][a-zA-Z0-9_]{0,63}");
  private static final List<String> TYPES = List.of("text", "number", "date", "boolean", "select");

  private final JdbcTemplate jdbc;
  private final AuditService audit;

  public MetadataService(JdbcTemplate jdbc, AuditService audit) {
    this.jdbc = jdbc;
    this.audit = audit;
  }

  @Transactional(readOnly = true)
  public List<SchemaView> listSchemas() {
    return jdbc.query("SELECT id, name, description, fields::text FROM metadata_schemas WHERE tenant_id = ? ORDER BY name",
        (rs, i) -> new SchemaView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
            Json.read(rs.getString(4), new TypeReference<List<FieldDef>>() {})),
        Security.current().requireTenant());
  }

  @Transactional
  public SchemaView saveSchema(UUID id, String name, String description, List<FieldDef> fields) {
    CurrentUser u = Security.current();
    u.requirePermission("METADATA_MANAGE");
    for (FieldDef f : fields) {
      if (!KEY.matcher(f.key()).matches() || !TYPES.contains(f.type())) {
        throw ApiException.badRequest("INVALID_SCHEMA", "Invalid field definition " + f.key());
      }
      if ("select".equals(f.type()) && (f.options() == null || f.options().isEmpty())) {
        throw ApiException.badRequest("INVALID_SCHEMA", "Select field " + f.key() + " needs options");
      }
    }
    UUID sid = id == null ? Ids.newId() : id;
    if (id == null) {
      jdbc.update("INSERT INTO metadata_schemas (id, tenant_id, name, description, fields) VALUES (?, ?, ?, ?, ?::jsonb)",
          sid, u.requireTenant(), name, description, Json.write(fields));
    } else if (jdbc.update("UPDATE metadata_schemas SET name = ?, description = ?, fields = ?::jsonb WHERE id = ? AND tenant_id = ?",
        name, description, Json.write(fields), id, u.requireTenant()) == 0) {
      throw ApiException.notFound("Metadata schema");
    }
    audit.record(id == null ? "METADATA_SCHEMA_CREATED" : "METADATA_SCHEMA_UPDATED", "METADATA_SCHEMA", sid, null,
        Map.of("name", name));
    return new SchemaView(sid, name, description, fields);
  }

  @Transactional
  public void deleteSchema(UUID id) {
    CurrentUser u = Security.current();
    u.requirePermission("METADATA_MANAGE");
    Integer used = jdbc.queryForObject("SELECT count(*) FROM document_metadata WHERE tenant_id = ? AND metadata_schema_id = ?",
        Integer.class, u.requireTenant(), id);
    if (used != null && used > 0) {
      throw ApiException.conflict("SCHEMA_IN_USE", "Schema is used by " + used + " documents");
    }
    jdbc.update("DELETE FROM metadata_schemas WHERE id = ? AND tenant_id = ?", id, u.requireTenant());
  }

  /** Validates and normalizes custom metadata against an optional schema. */
  public Map<String, Object> validate(UUID tenantId, UUID schemaId, Map<String, Object> values) {
    Map<String, Object> in = values == null ? Map.of() : values;
    if (Json.write(in).length() > 64 * 1024) {
      throw ApiException.badRequest("METADATA_TOO_LARGE", "Metadata must be smaller than 64 KiB");
    }
    if (schemaId == null) {
      for (String k : in.keySet()) {
        if (!KEY.matcher(k).matches()) {
          throw ApiException.badRequest("INVALID_METADATA", "Invalid metadata key " + k);
        }
      }
      return new LinkedHashMap<>(in);
    }
    String json = jdbc.query("SELECT fields::text FROM metadata_schemas WHERE id = ? AND tenant_id = ?",
        rs -> rs.next() ? rs.getString(1) : null, schemaId, tenantId);
    if (json == null) {
      throw ApiException.badRequest("INVALID_SCHEMA", "Unknown metadata schema");
    }
    List<FieldDef> fields = Json.read(json, new TypeReference<List<FieldDef>>() {});
    Map<String, Object> out = new LinkedHashMap<>();
    for (FieldDef f : fields) {
      Object v = in.get(f.key());
      if (v == null || (v instanceof String s && s.isBlank())) {
        if (f.required()) {
          throw ApiException.badRequest("INVALID_METADATA", "Field '" + f.label() + "' is required");
        }
        continue;
      }
      switch (f.type()) {
        case "number" -> {
          try {
            out.put(f.key(), v instanceof Number n ? n : Double.parseDouble(v.toString()));
          } catch (NumberFormatException e) {
            throw ApiException.badRequest("INVALID_METADATA", "Field '" + f.label() + "' must be a number");
          }
        }
        case "boolean" -> out.put(f.key(), v instanceof Boolean b ? b : Boolean.parseBoolean(v.toString()));
        case "date" -> {
          if (!v.toString().matches("\\d{4}-\\d{2}-\\d{2}")) {
            throw ApiException.badRequest("INVALID_METADATA", "Field '" + f.label() + "' must be YYYY-MM-DD");
          }
          out.put(f.key(), v.toString());
        }
        case "select" -> {
          if (!f.options().contains(v.toString())) {
            throw ApiException.badRequest("INVALID_METADATA", "Field '" + f.label() + "' has an invalid option");
          }
          out.put(f.key(), v.toString());
        }
        default -> out.put(f.key(), v.toString());
      }
    }
    return out;
  }

  @Transactional
  public void saveDocumentMetadata(UUID tenantId, UUID documentId, UUID schemaId, Map<String, Object> values) {
    jdbc.update("INSERT INTO document_metadata (document_id, tenant_id, metadata_schema_id, metadata_json, updated_at) "
            + "VALUES (?, ?, ?, ?::jsonb, NOW()) ON CONFLICT (document_id) DO UPDATE SET metadata_schema_id = EXCLUDED.metadata_schema_id, "
            + "metadata_json = EXCLUDED.metadata_json, updated_at = NOW()",
        documentId, tenantId, schemaId, Json.write(values));
  }

  @Transactional
  public void setTags(UUID tenantId, UUID documentId, List<String> tags) {
    jdbc.update("DELETE FROM document_tag_mapping WHERE tenant_id = ? AND document_id = ?", tenantId, documentId);
    for (String raw : tags.stream().map(String::trim).filter(t -> !t.isEmpty()).distinct().toList()) {
      if (raw.length() > 100) {
        throw ApiException.badRequest("INVALID_TAG", "Tags must be at most 100 characters");
      }
      UUID tagId = jdbc.query("SELECT id FROM tags WHERE tenant_id = ? AND lower(name) = lower(?)",
          rs -> rs.next() ? rs.getObject(1, UUID.class) : null, tenantId, raw);
      if (tagId == null) {
        tagId = Ids.newId();
        jdbc.update("INSERT INTO tags (id, tenant_id, name) VALUES (?, ?, ?) ON CONFLICT DO NOTHING", tagId, tenantId, raw);
        tagId = jdbc.queryForObject("SELECT id FROM tags WHERE tenant_id = ? AND lower(name) = lower(?)", UUID.class, tenantId, raw);
      }
      jdbc.update("INSERT INTO document_tag_mapping (tenant_id, document_id, tag_id) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
          tenantId, documentId, tagId);
    }
  }

  public List<String> tags(UUID tenantId, UUID documentId) {
    return jdbc.queryForList("SELECT t.name FROM document_tag_mapping m JOIN tags t ON t.id = m.tag_id "
        + "WHERE m.tenant_id = ? AND m.document_id = ? ORDER BY lower(t.name)", String.class, tenantId, documentId);
  }

  public record DocumentMetadata(UUID schemaId, Map<String, Object> values) {}

  public DocumentMetadata metadata(UUID tenantId, UUID documentId) {
    return jdbc.query("SELECT metadata_schema_id, metadata_json::text FROM document_metadata WHERE tenant_id = ? AND document_id = ?",
        rs -> rs.next() ? new DocumentMetadata(rs.getObject(1, UUID.class), Json.readMap(rs.getString(2)))
            : new DocumentMetadata(null, Map.of()), tenantId, documentId);
  }

  @Transactional(readOnly = true)
  public List<TagView> listTags(String prefix) {
    UUID tenantId = Security.current().requireTenant();
    List<TagView> out = new ArrayList<>(jdbc.query("SELECT t.id, t.name, count(m.document_id) FROM tags t "
            + "LEFT JOIN document_tag_mapping m ON m.tag_id = t.id WHERE t.tenant_id = ? "
            + "AND (?::text IS NULL OR lower(t.name) LIKE lower(?) || '%') GROUP BY t.id, t.name ORDER BY count(m.document_id) DESC, t.name LIMIT 200",
        (rs, i) -> new TagView(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3)), tenantId, prefix, prefix));
    return out;
  }
}

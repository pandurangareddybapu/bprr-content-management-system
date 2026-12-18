package com.bprr.ecm.content.application;

import com.bprr.ecm.access.application.AccessService;
import com.bprr.ecm.access.application.AclService;
import com.bprr.ecm.access.domain.Permission;
import com.bprr.ecm.audit.application.AuditService;
import com.bprr.ecm.common.api.ApiException;
import com.bprr.ecm.common.security.CurrentUser;
import com.bprr.ecm.common.security.Security;
import com.bprr.ecm.common.util.Ids;
import com.bprr.ecm.content.application.ContentViews.FolderListing;
import com.bprr.ecm.content.application.ContentViews.FolderView;
import com.bprr.ecm.content.application.ContentViews.PathItem;
import com.bprr.ecm.content.domain.Folder;
import com.bprr.ecm.content.infrastructure.FolderRepository;
import com.bprr.ecm.content.infrastructure.FolderTreeRepository;
import com.bprr.ecm.events.OutboxService;
import com.bprr.ecm.events.Topics;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FolderService {

  private final FolderRepository folders;
  private final FolderTreeRepository tree;
  private final AccessService access;
  private final AclService acl;
  private final AuditService audit;
  private final OutboxService outbox;
  private final DocumentQueryService documents;
  private final NamedParameterJdbcTemplate named;
  private final JdbcTemplate jdbc;
  private final EntityManager em;

  public FolderService(FolderRepository folders, FolderTreeRepository tree, AccessService access, AclService acl,
                       AuditService audit, OutboxService outbox, DocumentQueryService documents,
                       NamedParameterJdbcTemplate named, JdbcTemplate jdbc, EntityManager em) {
    this.folders = folders;
    this.tree = tree;
    this.access = access;
    this.acl = acl;
    this.audit = audit;
    this.outbox = outbox;
    this.documents = documents;
    this.named = named;
    this.jdbc = jdbc;
    this.em = em;
  }

  public Folder load(UUID id) {
    CurrentUser u = Security.current();
    Folder f = folders.findById(id).orElseThrow(() -> ApiException.notFound("Folder"));
    if (!f.getTenantId().equals(u.requireTenant()) || f.isDeleted()) {
      throw ApiException.notFound("Folder");
    }
    return f;
  }

  @Transactional
  public FolderView create(UUID parentId, String name, UUID departmentId) {
    CurrentUser u = Security.current();
    UUID tenantId = u.requireTenant();
    validateName(name);
    Folder parent = null;
    if (parentId != null) {
      parent = load(parentId);
      access.requireFolder(u, parent, Permission.WRITE, "FOLDER_CREATE");
    } else {
      u.requirePermission("DOCUMENT_CREATE");
    }
    Folder f = new Folder(Ids.newId(), tenantId, parent, name.trim(),
        u.userId(), departmentId != null ? departmentId : parent == null ? null : parent.getDepartmentId());
    folders.saveAndFlush(f);
    audit.record("FOLDER_CREATED", "FOLDER", f.getId(), null, Map.of("name", f.getName()));
    return view(f, Permission.MANAGE);
  }

  @Transactional(readOnly = true)
  public FolderView get(UUID id) {
    Folder f = load(id);
    Permission p = access.requireFolder(Security.current(), f, Permission.READ, "FOLDER_READ");
    return view(f, p);
  }

  @Transactional(readOnly = true)
  public FolderListing children(UUID folderId, String cursor, Integer limit, String sort) {
    CurrentUser u = Security.current();
    UUID tenantId = u.requireTenant();
    FolderView folderView = null;
    List<PathItem> path = List.of();
    if (folderId != null) {
      Folder f = load(folderId);
      Permission p = access.requireFolder(u, f, Permission.READ, "FOLDER_READ");
      folderView = view(f, p);
      path = folderView.path();
    }
    List<FolderView> subfolders = List.of();
    if (cursor == null || cursor.isBlank()) {
      MapSqlParameterSource params = new MapSqlParameterSource("tenant", tenantId).addValue("parent", folderId);
      access.bind(params, access.principals(u));
      subfolders = named.query("SELECT f.*, u.display_name AS owner_name FROM folders f JOIN users u ON u.id = f.owner_id "
              + "WHERE f.tenant_id = :tenant AND f.deleted_at IS NULL AND "
              + (folderId == null ? "f.parent_id IS NULL" : "f.parent_id = :parent") + " AND "
              + AccessService.folderReadPredicate("f") + " ORDER BY lower(f.name) LIMIT 2000",
          params, (rs, i) -> new FolderView(rs.getObject("id", UUID.class), rs.getObject("parent_id", UUID.class),
              rs.getString("name"), rs.getObject("owner_id", UUID.class), rs.getString("owner_name"),
              rs.getObject("department_id", UUID.class), rs.getBoolean("inherit_acl"),
              rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant(), null, null));
    }
    DocumentQueryService.Page page = documents.list(new DocumentQueryService.Filter(
        folderId == null ? DocumentQueryService.Scope.ROOT : DocumentQueryService.Scope.FOLDER, folderId, null, null,
        sort), cursor, limit);
    return new FolderListing(folderView, path, subfolders, page.items(), page.nextCursor());
  }

  @Transactional
  public FolderView update(UUID id, String name, UUID departmentId) {
    CurrentUser u = Security.current();
    Folder f = load(id);
    access.requireFolder(u, f, Permission.WRITE, "FOLDER_UPDATE");
    if (name != null) {
      validateName(name);
      f.setName(name.trim());
    }
    if (departmentId != null) {
      f.setDepartmentId(departmentId);
    }
    folders.flush();
    audit.record("FOLDER_UPDATED", "FOLDER", id, null, Map.of("name", f.getName()));
    return view(f, access.folderPermission(u, f));
  }

  @Transactional
  public FolderView move(UUID id, UUID targetParentId) {
    CurrentUser u = Security.current();
    Folder f = load(id);
    access.requireFolder(u, f, Permission.MANAGE, "FOLDER_MOVE");
    Folder target = null;
    if (targetParentId != null) {
      target = load(targetParentId);
      access.requireFolder(u, target, Permission.WRITE, "FOLDER_MOVE");
      if (target.getId().equals(f.getId()) || Arrays.asList(target.getAncestorIds()).contains(f.getId())) {
        throw ApiException.badRequest("INVALID_MOVE", "A folder cannot be moved into itself or its descendants");
      }
    } else {
      u.requirePermission("DOCUMENT_CREATE");
    }
    f.placeUnder(target);
    em.flush();
    List<UUID> affected = tree.recomputeSubtree(u.requireTenant(), f.getId());
    reindex(u.requireTenant(), affected);
    audit.record("FOLDER_MOVED", "FOLDER", id, null,
        Map.of("targetParentId", String.valueOf(targetParentId), "affectedDocuments", affected.size()));
    return view(f, access.folderPermission(u, f));
  }

  @Transactional
  public void delete(UUID id) {
    CurrentUser u = Security.current();
    Folder f = load(id);
    access.requireFolder(u, f, Permission.MANAGE, "FOLDER_DELETE");
    if (tree.hasLiveChildren(u.requireTenant(), id)) {
      throw ApiException.conflict("FOLDER_NOT_EMPTY", "Folder is not empty");
    }
    f.setDeletedAt(Instant.now());
    audit.record("FOLDER_DELETED", "FOLDER", id, null, Map.of("name", f.getName()));
  }

  @Transactional(readOnly = true)
  public AclService.AclView getAcl(UUID id) {
    Folder f = load(id);
    access.requireFolder(Security.current(), f, Permission.READ, "FOLDER_ACL_READ");
    return acl.view(f.getTenantId(), f.getId(), f.getAclPath(), f.isInheritAcl());
  }

  @Transactional
  public AclService.AclView setAcl(UUID id, boolean inheritAcl, List<AclService.AclEntryInput> entries) {
    CurrentUser u = Security.current();
    Folder f = load(id);
    access.requireFolder(u, f, Permission.MANAGE, "FOLDER_ACL_UPDATE");
    acl.replace(u.requireTenant(), "FOLDER", id, entries, u.userId());
    if (f.isInheritAcl() != inheritAcl) {
      Folder parent = f.getParentId() == null ? null : folders.findById(f.getParentId()).orElse(null);
      f.setInheritAcl(inheritAcl, parent);
      em.flush();
      reindex(u.requireTenant(), tree.recomputeSubtree(u.requireTenant(), id));
    } else {
      reindexSubtree(u.requireTenant(), id);
    }
    audit.record("FOLDER_ACL_UPDATED", "FOLDER", id, null, Map.of("inheritAcl", inheritAcl, "entries", entries.size()));
    return acl.view(f.getTenantId(), f.getId(), f.getAclPath(), f.isInheritAcl());
  }

  /** Breadcrumb from the root to (and including) the folder. */
  public List<PathItem> path(Folder f) {
    if (f == null) {
      return List.of();
    }
    Map<UUID, String> names = new HashMap<>();
    if (f.getAncestorIds().length > 0) {
      jdbc.query("SELECT id, name FROM folders WHERE tenant_id = ? AND id = ANY(?)",
          rs -> {
            names.put(rs.getObject(1, UUID.class), rs.getString(2));
          },
          f.getTenantId(), jdbc.execute((java.sql.Connection c) -> c.createArrayOf("uuid", f.getAncestorIds())));
    }
    List<PathItem> path = new java.util.ArrayList<>();
    for (UUID a : f.getAncestorIds()) {
      path.add(new PathItem(a, names.getOrDefault(a, "…")));
    }
    path.add(new PathItem(f.getId(), f.getName()));
    return path;
  }

  private void reindexSubtree(UUID tenantId, UUID folderId) {
    reindex(tenantId, jdbc.queryForList("SELECT d.id FROM documents d JOIN folders f ON f.id = d.folder_id "
        + "WHERE d.tenant_id = ? AND (f.id = ? OR ? = ANY(f.ancestor_ids)) AND d.deleted_at IS NULL",
        UUID.class, tenantId, folderId, folderId));
  }

  private void reindex(UUID tenantId, List<UUID> documentIds) {
    for (UUID d : documentIds) {
      outbox.publish(Topics.DOCUMENT_UPDATED, tenantId, d, null, Map.of("reason", "acl"));
    }
  }

  private FolderView view(Folder f, Permission p) {
    String owner = jdbc.query("SELECT display_name FROM users WHERE id = ?", rs -> rs.next() ? rs.getString(1) : null,
        f.getOwnerId());
    return new FolderView(f.getId(), f.getParentId(), f.getName(), f.getOwnerId(), owner, f.getDepartmentId(),
        f.isInheritAcl(), f.getCreatedAt(), f.getUpdatedAt(), p.name(), path(f));
  }

  static void validateName(String name) {
    if (name == null || name.isBlank() || name.length() > 255 || name.contains("/") || name.contains("\\")
        || name.equals(".") || name.equals("..") || name.chars().anyMatch(c -> c < 32)) {
      throw ApiException.badRequest("INVALID_NAME", "Invalid name");
    }
  }
}

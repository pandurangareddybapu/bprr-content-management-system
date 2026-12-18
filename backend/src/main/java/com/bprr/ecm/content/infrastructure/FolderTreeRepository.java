package com.bprr.ecm.content.infrastructure;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Set-based maintenance of materialized folder paths (ancestors and inherited ACL paths). */
@Repository
public class FolderTreeRepository {
  private final JdbcTemplate jdbc;

  public FolderTreeRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * Recomputes {@code ancestor_ids} and {@code acl_path} for every descendant of
   * {@code rootId} (whose own row must already be correct), then for every
   * document in the subtree. Returns the affected document ids.
   */
  public List<UUID> recomputeSubtree(UUID tenantId, UUID rootId) {
    jdbc.update("WITH RECURSIVE tree AS ("
        + "  SELECT f.id, f.acl_path, f.ancestor_ids FROM folders f WHERE f.id = ? AND f.tenant_id = ? "
        + "  UNION ALL "
        + "  SELECT c.id, CASE WHEN c.inherit_acl THEN t.acl_path || c.id ELSE ARRAY[c.id] END, t.ancestor_ids || t.id "
        + "  FROM folders c JOIN tree t ON c.parent_id = t.id WHERE c.tenant_id = ?"
        + ") UPDATE folders f SET acl_path = tree.acl_path, ancestor_ids = tree.ancestor_ids, "
        + "row_version = f.row_version + 1 FROM tree WHERE f.id = tree.id AND f.id <> ?",
        rootId, tenantId, tenantId, rootId);
    return jdbc.queryForList("UPDATE documents d SET acl_path = CASE WHEN d.inherit_acl THEN f.acl_path || d.id "
        + "ELSE ARRAY[d.id] END, row_version = d.row_version + 1 FROM folders f WHERE d.folder_id = f.id AND d.tenant_id = ? "
        + "AND (f.id = ? OR ? = ANY(f.ancestor_ids)) RETURNING d.id", UUID.class, tenantId, rootId, rootId);
  }

  public boolean hasLiveChildren(UUID tenantId, UUID folderId) {
    Integer n = jdbc.queryForObject("SELECT (SELECT count(*) FROM folders WHERE tenant_id = ? AND parent_id = ? AND deleted_at IS NULL)"
        + " + (SELECT count(*) FROM documents WHERE tenant_id = ? AND folder_id = ? AND deleted_at IS NULL)",
        Integer.class, tenantId, folderId, tenantId, folderId);
    return n != null && n > 0;
  }
}

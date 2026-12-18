package com.bprr.ecm.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.bprr.ecm.access.domain.Permission;
import com.bprr.ecm.content.domain.ContentCategory;
import com.bprr.ecm.content.domain.Folder;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ContentCategoryTest {

  @Test
  void classifiesMimeTypes() {
    assertThat(ContentCategory.fromMime("image/png")).isEqualTo(ContentCategory.IMAGE);
    assertThat(ContentCategory.fromMime("video/mp4")).isEqualTo(ContentCategory.VIDEO);
    assertThat(ContentCategory.fromMime("audio/mpeg")).isEqualTo(ContentCategory.AUDIO);
    assertThat(ContentCategory.fromMime("application/pdf")).isEqualTo(ContentCategory.DOCUMENT);
    assertThat(ContentCategory.fromMime(
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document")).isEqualTo(ContentCategory.DOCUMENT);
    assertThat(ContentCategory.fromMime("application/zip")).isEqualTo(ContentCategory.ARCHIVE);
    assertThat(ContentCategory.fromMime(null)).isEqualTo(ContentCategory.OTHER);
  }

  @Test
  void permissionsAreHierarchical() {
    assertThat(Permission.MANAGE.includes(Permission.WRITE)).isTrue();
    assertThat(Permission.WRITE.includes(Permission.READ)).isTrue();
    assertThat(Permission.READ.includes(Permission.WRITE)).isFalse();
    assertThat(Permission.ofLevel(0)).isEqualTo(Permission.NONE);
  }

  @Test
  void aclPathFollowsInheritance() {
    UUID tenant = UUID.randomUUID();
    Folder root = new Folder(UUID.randomUUID(), tenant, null, "root", UUID.randomUUID(), null);
    Folder child = new Folder(UUID.randomUUID(), tenant, root, "child", UUID.randomUUID(), null);
    Folder grandchild = new Folder(UUID.randomUUID(), tenant, child, "gc", UUID.randomUUID(), null);
    assertThat(grandchild.getAclPath()).containsExactly(root.getId(), child.getId(), grandchild.getId());
    assertThat(grandchild.getAncestorIds()).containsExactly(root.getId(), child.getId());
    child.setInheritAcl(false, root);
    assertThat(child.getAclPath()).containsExactly(child.getId());
    assertThat(child.getAncestorIds()).containsExactly(root.getId());
  }
}

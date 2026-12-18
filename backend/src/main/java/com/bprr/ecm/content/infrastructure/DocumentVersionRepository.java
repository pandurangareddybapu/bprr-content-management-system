package com.bprr.ecm.content.infrastructure;

import com.bprr.ecm.content.domain.DocumentVersion;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface DocumentVersionRepository extends JpaRepository<DocumentVersion, UUID> {
  List<DocumentVersion> findByDocumentIdOrderByVersionNumberDesc(UUID documentId);

  @Query("select coalesce(max(v.versionNumber), 0) from DocumentVersion v where v.documentId = ?1")
  int maxVersion(UUID documentId);
}

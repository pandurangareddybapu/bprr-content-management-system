package com.bprr.ecm.content.infrastructure;

import com.bprr.ecm.content.domain.Folder;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FolderRepository extends JpaRepository<Folder, UUID> {}

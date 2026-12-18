package com.bprr.ecm.storage.infrastructure;

import com.bprr.ecm.storage.domain.StorageObject;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StorageObjectRepository extends JpaRepository<StorageObject, UUID> {}

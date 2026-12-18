package com.bprr.ecm.processing.application;

import com.bprr.ecm.events.DomainEvent;
import java.util.UUID;

/** Everything a worker needs about the version it processes. */
public record JobContext(
    DomainEvent event,
    JobStore.Job job,
    UUID tenantId,
    UUID documentId,
    UUID versionId,
    int versionNumber,
    UUID storageObjectId,
    String bucket,
    String objectKey,
    String mimeType,
    String category,
    long sizeBytes,
    String originalFilename) {}

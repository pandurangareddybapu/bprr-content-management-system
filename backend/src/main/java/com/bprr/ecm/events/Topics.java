package com.bprr.ecm.events;

import java.util.List;

/** Kafka topic names (logical; an optional prefix is applied per environment). */
public final class Topics {
  private Topics() {}

  public static final String UPLOAD_COMPLETED = "content.upload.completed";
  public static final String SCAN_REQUESTED = "content.security.scan.requested";
  public static final String SCAN_COMPLETED = "content.security.scan.completed";
  public static final String EXTRACT_REQUESTED = "content.document.extract.requested";
  public static final String EXTRACT_COMPLETED = "content.document.extract.completed";
  public static final String OCR_REQUESTED = "content.ocr.requested";
  public static final String OCR_COMPLETED = "content.ocr.completed";
  public static final String MEDIA_REQUESTED = "content.media.transcode.requested";
  public static final String MEDIA_COMPLETED = "content.media.transcode.completed";
  public static final String INDEX_REQUESTED = "content.index.requested";
  public static final String INDEX_COMPLETED = "content.index.completed";
  public static final String PROCESSING_FAILED = "content.processing.failed";
  public static final String DOCUMENT_UPDATED = "content.document.updated";
  public static final String DOCUMENT_DELETED = "content.document.deleted";
  public static final String WORKFLOW_TASK_ASSIGNED = "workflow.task.assigned";
  public static final String WORKFLOW_COMPLETED = "workflow.instance.completed";
  public static final String SHARE_CREATED = "collaboration.share.created";

  public static final List<String> ALL = List.of(
      UPLOAD_COMPLETED, SCAN_REQUESTED, SCAN_COMPLETED, EXTRACT_REQUESTED, EXTRACT_COMPLETED,
      OCR_REQUESTED, OCR_COMPLETED, MEDIA_REQUESTED, MEDIA_COMPLETED, INDEX_REQUESTED, INDEX_COMPLETED,
      PROCESSING_FAILED, DOCUMENT_UPDATED, DOCUMENT_DELETED, WORKFLOW_TASK_ASSIGNED, WORKFLOW_COMPLETED,
      SHARE_CREATED);
}

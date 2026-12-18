package com.bprr.ecm.processing.application;

import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.events.DomainEvent;
import com.bprr.ecm.events.EventHandler;
import com.bprr.ecm.events.OutboxService;
import com.bprr.ecm.events.Topics;
import com.bprr.ecm.notification.application.NotificationService;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Processing orchestrator (content-processing-service boundary). Drives each
 * uploaded version through: security scan -> (publish) -> extraction / OCR,
 * thumbnails, previews, transcoding -> search indexing -> READY.
 */
@Component
public class ProcessingOrchestrator implements EventHandler {
  private static final Logger log = LoggerFactory.getLogger(ProcessingOrchestrator.class);

  private final JobStore jobs;
  private final OutboxService outbox;
  private final JdbcTemplate jdbc;
  private final NotificationService notifications;
  private final EcmProperties props;

  public ProcessingOrchestrator(JobStore jobs, OutboxService outbox, JdbcTemplate jdbc,
                                NotificationService notifications, EcmProperties props) {
    this.jobs = jobs;
    this.outbox = outbox;
    this.jdbc = jdbc;
    this.notifications = notifications;
    this.props = props;
  }

  @Override
  public String consumerName() {
    return "processing-orchestrator";
  }

  @Override
  public Set<String> topics() {
    return Set.of(Topics.UPLOAD_COMPLETED, Topics.SCAN_COMPLETED, Topics.EXTRACT_COMPLETED, Topics.OCR_COMPLETED,
        Topics.MEDIA_COMPLETED, Topics.INDEX_COMPLETED, Topics.PROCESSING_FAILED);
  }

  private record VersionInfo(UUID tenantId, UUID documentId, int versionNumber, String mime, String category,
                             String processingStatus, UUID createdBy, String documentName, int currentVersionNo,
                             String documentStatus) {}

  @Override
  public void handle(DomainEvent e) {
    VersionInfo v = load(e.versionId());
    if (v == null) {
      return;
    }
    switch (e.type()) {
      case Topics.UPLOAD_COMPLETED -> {
        jdbc.update("UPDATE document_versions SET processing_status = 'SCANNING' WHERE id = ?", e.versionId());
        request(v, e.versionId(), "SECURITY_SCAN", Topics.SCAN_REQUESTED, Map.of(
            "declaredChecksum", e.str("declaredChecksum") == null ? "" : e.str("declaredChecksum")));
      }
      case Topics.SCAN_COMPLETED -> onScanned(e, v);
      case Topics.EXTRACT_COMPLETED -> {
        int textLength = e.data().get("textLength") instanceof Number n ? n.intValue() : 0;
        boolean ocrCandidate = "IMAGE".equals(v.category()) || "application/pdf".equals(v.mime());
        if (textLength < 20 && ocrCandidate && props.getProcessing().isOcrEnabled()) {
          request(v, e.versionId(), "OCR", Topics.OCR_REQUESTED, Map.of());
        } else {
          request(v, e.versionId(), "INDEX", Topics.INDEX_REQUESTED, Map.of());
        }
      }
      case Topics.OCR_COMPLETED -> request(v, e.versionId(), "INDEX", Topics.INDEX_REQUESTED, Map.of());
      case Topics.PROCESSING_FAILED -> {
        String jobType = e.str("jobType");
        if ("EXTRACT".equals(jobType) || "OCR".equals(jobType)) {
          // keep the document searchable by its metadata even when text extraction failed
          request(v, e.versionId(), "INDEX", Topics.INDEX_REQUESTED, Map.of());
        }
        if ("SECURITY_SCAN".equals(jobType)) {
          jdbc.update("UPDATE document_versions SET processing_status = 'FAILED' WHERE id = ?", e.versionId());
        }
        notifications.notify(v.tenantId(), v.createdBy(), "PROCESSING_FAILED",
            "Processing failed for " + v.documentName(), jobType + ": " + e.str("error"),
            "/documents/" + v.documentId());
        finalizeIfDone(e.versionId(), v);
      }
      default -> finalizeIfDone(e.versionId(), v);
    }
  }

  private void onScanned(DomainEvent e, VersionInfo v) {
    if (!e.flag("clean")) {
      if (v.currentVersionNo() == 0) {
        jdbc.update("UPDATE documents SET status = 'QUARANTINED', updated_at = NOW() WHERE id = ?", v.documentId());
      }
      notifications.notify(v.tenantId(), v.createdBy(), "CONTENT_REJECTED",
          "Upload rejected: " + v.documentName(), e.str("reason"), "/documents/" + v.documentId());
      log.warn("Version {} rejected by security scan: {}", e.versionId(), e.str("reason"));
      return;
    }
    // Publish the version: it becomes current if it is the newest scanned version.
    jdbc.update("UPDATE documents d SET current_version_id = v.id, current_version_no = v.version_number, "
            + "size_bytes = v.size_bytes, mime_type = v.mime_type, content_category = ?, "
            + "status = CASE WHEN d.status IN ('PROCESSING','UPLOADING') THEN 'ACTIVE' ELSE d.status END, "
            + "row_version = d.row_version + 1, updated_at = NOW() "
            + "FROM document_versions v WHERE v.id = ? AND d.id = v.document_id AND v.version_number > d.current_version_no",
        com.bprr.ecm.content.domain.ContentCategory.fromMime(v.mime()).name(), e.versionId());
    VersionInfo fresh = load(e.versionId());
    String category = fresh.category();
    String mime = fresh.mime() == null ? "" : fresh.mime();
    boolean jobCreated = false;
    if (!"VIDEO".equals(category) && !"AUDIO".equals(category)) {
      request(fresh, e.versionId(), "EXTRACT", Topics.EXTRACT_REQUESTED, Map.of());
      jobCreated = true;
    }
    if ("IMAGE".equals(category) || "VIDEO".equals(category) || mime.equals("application/pdf")) {
      request(fresh, e.versionId(), "THUMBNAIL", Topics.MEDIA_REQUESTED, Map.of("jobType", "THUMBNAIL"));
    }
    if (("VIDEO".equals(category) && !List.of("video/mp4", "video/webm").contains(mime))
        || ("AUDIO".equals(category) && !List.of("audio/mpeg", "audio/mp4", "audio/ogg", "audio/wav", "audio/webm").contains(mime))) {
      request(fresh, e.versionId(), "TRANSCODE", Topics.MEDIA_REQUESTED, Map.of("jobType", "TRANSCODE"));
    }
    if (mime.contains("officedocument") || mime.contains("msword") || mime.contains("ms-excel")
        || mime.contains("ms-powerpoint") || mime.contains("opendocument") || mime.equals("application/rtf")) {
      request(fresh, e.versionId(), "PREVIEW", Topics.MEDIA_REQUESTED, Map.of("jobType", "PREVIEW"));
    }
    if (!jobCreated) {
      request(fresh, e.versionId(), "INDEX", Topics.INDEX_REQUESTED, Map.of());
    }
    // Make the document immediately discoverable by name/metadata while text extraction runs.
    outbox.publish(Topics.DOCUMENT_UPDATED, fresh.tenantId(), fresh.documentId(), e.versionId(), Map.of("reason", "published"));
  }

  private void request(VersionInfo v, UUID versionId, String jobType, String topic, Map<String, Object> data) {
    JobStore.Job job = jobs.ensure(v.tenantId(), v.documentId(), versionId, jobType, props.getProcessing().getMaxAttempts());
    if (job.isTerminal()) {
      return;
    }
    outbox.publish(topic, v.tenantId(), v.documentId(), versionId, data);
  }

  private void finalizeIfDone(UUID versionId, VersionInfo v) {
    List<JobStore.Job> all = jobs.forVersion(versionId);
    boolean pending = all.stream().anyMatch(j -> !j.isTerminal());
    if (pending || "INFECTED".equals(v.processingStatus()) || "READY".equals(v.processingStatus())) {
      return;
    }
    boolean scanOk = all.stream().anyMatch(j -> "SECURITY_SCAN".equals(j.jobType()) && "SUCCEEDED".equals(j.status()));
    if (!scanOk) {
      return;
    }
    jdbc.update("UPDATE document_versions SET processing_status = 'READY' WHERE id = ? AND processing_status <> 'READY'",
        versionId);
    long dead = all.stream().filter(j -> "DEAD".equals(j.status())).count();
    notifications.notify(v.tenantId(), v.createdBy(), "DOCUMENT_READY",
        v.documentName() + " is ready",
        "Version " + v.versionNumber() + " finished processing" + (dead > 0 ? " with " + dead + " failed step(s)" : "."),
        "/documents/" + v.documentId());
  }

  private VersionInfo load(UUID versionId) {
    if (versionId == null) {
      return null;
    }
    return jdbc.query("SELECT v.tenant_id, v.document_id, v.version_number, v.mime_type, d.content_category, "
            + "v.processing_status, v.created_by, d.name, d.current_version_no, d.status FROM document_versions v "
            + "JOIN documents d ON d.id = v.document_id WHERE v.id = ?",
        rs -> rs.next() ? new VersionInfo(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getInt(3),
            rs.getString(4), rs.getString(5), rs.getString(6), rs.getObject(7, UUID.class), rs.getString(8),
            rs.getInt(9), rs.getString(10)) : null, versionId);
  }
}

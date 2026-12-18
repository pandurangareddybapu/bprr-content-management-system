package com.bprr.ecm.processing.workers;

import com.bprr.ecm.audit.application.AuditService;
import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.events.DomainEvent;
import com.bprr.ecm.events.OutboxService;
import com.bprr.ecm.events.Topics;
import com.bprr.ecm.processing.application.JobContext;
import com.bprr.ecm.processing.application.JobStore;
import com.bprr.ecm.processing.application.JobWorker;
import com.bprr.ecm.processing.infrastructure.ClamAvClient;
import com.bprr.ecm.storage.application.StorageService;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.BufferedInputStream;
import java.io.InputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.tika.Tika;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Validates quarantined uploads before publication: SHA-256 checksum,
 * magic-byte type detection (the client-declared type is not trusted),
 * blocked-type policy and ClamAV malware scanning. Clean objects are promoted
 * from the staging area to the originals bucket; rejected objects are moved to
 * the quarantine bucket for forensics.
 */
@Component
public class SecurityScanWorker extends JobWorker<SecurityScanWorker.Result> {

  public record Result(boolean clean, String reason, String checksum, String detectedType, String targetBucket,
                       String targetKey, String signature) {}

  private static final Set<String> EXECUTABLE_TYPES = Set.of(
      "application/x-msdownload", "application/x-dosexec", "application/x-executable", "application/x-elf",
      "application/x-mach-o-executable", "application/x-sharedlib", "application/x-msdos-program");

  private final StorageService storage;
  private final ClamAvClient clamav;
  private final AuditService audit;
  private final Tika tika = new Tika();

  public SecurityScanWorker(JobStore jobs, OutboxService outbox, JdbcTemplate jdbc, EcmProperties props,
                            PlatformTransactionManager tm, MeterRegistry meters, StorageService storage,
                            ClamAvClient clamav, AuditService audit) {
    super(jobs, outbox, jdbc, props, tm, meters);
    this.storage = storage;
    this.clamav = clamav;
    this.audit = audit;
  }

  @Override
  public String consumerName() {
    return "security-scan-worker";
  }

  @Override
  protected String jobType(DomainEvent event) {
    return "SECURITY_SCAN";
  }

  @Override
  protected String requestTopic() {
    return Topics.SCAN_REQUESTED;
  }

  @Override
  protected String completedTopic() {
    return Topics.SCAN_COMPLETED;
  }

  @Override
  protected Outcome<Result> execute(JobContext ctx) throws Exception {
    String checksum;
    String detected;
    try (InputStream raw = storage.port().open(ctx.bucket(), ctx.objectKey());
         BufferedInputStream in = new BufferedInputStream(raw, 64 * 1024)) {
      in.mark(64 * 1024);
      detected = tika.detect(in, ctx.originalFilename());
      in.reset();
      MessageDigest sha = MessageDigest.getInstance("SHA-256");
      try (DigestInputStream din = new DigestInputStream(in, sha)) {
        din.transferTo(java.io.OutputStream.nullOutputStream());
      }
      checksum = HexFormat.of().formatHex(sha.digest());
    }
    String declared = ctx.event().str("declaredChecksum");
    String reason = null;
    String signature = null;
    if (declared != null && !declared.isBlank() && !declared.equalsIgnoreCase(checksum)) {
      reason = "Checksum mismatch: declared " + declared + ", actual " + checksum;
    }
    String detectedLc = detected == null ? "application/octet-stream" : detected.toLowerCase(Locale.ROOT);
    if (reason == null && (EXECUTABLE_TYPES.contains(detectedLc)
        || props.getStorage().getBlockedMimeTypes().contains(detectedLc))) {
      reason = "Blocked content type detected: " + detectedLc;
    }
    if (reason == null && clamav.enabled()) {
      try (InputStream in = storage.port().open(ctx.bucket(), ctx.objectKey())) {
        ClamAvClient.ScanResult r = clamav.scan(in);
        if (!r.clean()) {
          reason = "Malware detected";
          signature = r.signature();
        }
      }
    }
    boolean clean = reason == null;
    String targetBucket = storage.bucket(clean ? StorageService.Area.ORIGINALS : StorageService.Area.QUARANTINE);
    String targetKey = ctx.objectKey();
    storage.port().copy(ctx.bucket(), ctx.objectKey(), targetBucket, targetKey);
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("clean", clean);
    data.put("checksum", checksum);
    data.put("detectedType", detectedLc);
    if (!clean) {
      data.put("reason", reason);
      if (signature != null) {
        data.put("signature", signature);
      }
    }
    return Outcome.done(new Result(clean, reason, checksum, detectedLc, targetBucket, targetKey, signature), data);
  }

  @Override
  protected void commit(JobContext ctx, Result r) {
    jdbc.update("UPDATE storage_objects SET bucket = ?, object_key = ?, checksum_sha256 = ?, state = ?, content_type = ? "
            + "WHERE id = ?", r.targetBucket(), r.targetKey(), r.checksum(), r.clean() ? "ACTIVE" : "REJECTED",
        r.detectedType(), ctx.storageObjectId());
    String mime = effectiveMime(ctx.mimeType(), r.detectedType());
    jdbc.update("UPDATE document_versions SET checksum_sha256 = ?, mime_type = ?, processing_status = ? WHERE id = ?",
        r.checksum(), mime, r.clean() ? "PROCESSING" : "INFECTED", ctx.versionId());
    if (!r.clean()) {
      audit.recordSystem(ctx.tenantId(), "security-scan-worker", "CONTENT_REJECTED", "DOCUMENT", ctx.documentId(),
          ctx.documentId(), Map.of("version", ctx.versionNumber(), "reason", r.reason(),
              "signature", r.signature() == null ? "" : r.signature()));
    }
  }

  @Override
  protected void afterCommit(JobContext ctx, Result r) {
    storage.port().delete(ctx.bucket(), ctx.objectKey());
  }

  /**
   * Prefers the magic-byte detection over the client's declaration, except where
   * detection is generic (e.g. text/plain vs. text/csv, octet-stream, zip containers).
   */
  static String effectiveMime(String declared, String detected) {
    if (detected == null || detected.equals("application/octet-stream")) {
      return declared;
    }
    if (declared != null) {
      String d = declared.toLowerCase(Locale.ROOT);
      boolean genericText = detected.equals("text/plain") && d.startsWith("text/");
      boolean zipContainer = detected.equals("application/zip") && (d.contains("officedocument") || d.contains("opendocument"));
      if (genericText || zipContainer || d.equals(detected)) {
        return declared;
      }
    }
    return detected;
  }

}

package com.bprr.ecm.processing.workers;

import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.events.DomainEvent;
import com.bprr.ecm.events.OutboxService;
import com.bprr.ecm.events.Topics;
import com.bprr.ecm.processing.application.JobContext;
import com.bprr.ecm.processing.application.JobStore;
import com.bprr.ecm.processing.application.JobWorker;
import com.bprr.ecm.storage.application.StorageService;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.tika.exception.WriteLimitReachedException;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.sax.BodyContentHandler;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Text and metadata extraction with Apache Tika (bounded output). */
@Component
public class ExtractionWorker extends JobWorker<ExtractionWorker.Result> {

  public record Result(String text, Map<String, Object> metadata) {}

  private final StorageService storage;
  private final AutoDetectParser parser = new AutoDetectParser();

  public ExtractionWorker(JobStore jobs, OutboxService outbox, JdbcTemplate jdbc, EcmProperties props,
                          PlatformTransactionManager tm, MeterRegistry meters, StorageService storage) {
    super(jobs, outbox, jdbc, props, tm, meters);
    this.storage = storage;
  }

  @Override
  public String consumerName() {
    return "extraction-worker";
  }

  @Override
  protected String jobType(DomainEvent event) {
    return "EXTRACT";
  }

  @Override
  protected String requestTopic() {
    return Topics.EXTRACT_REQUESTED;
  }

  @Override
  protected String completedTopic() {
    return Topics.EXTRACT_COMPLETED;
  }

  @Override
  protected Outcome<Result> execute(JobContext ctx) throws Exception {
    if (ctx.sizeBytes() > props.getProcessing().getMaxExtractBytes()) {
      return Outcome.skip("File exceeds extraction size limit");
    }
    BodyContentHandler handler = new BodyContentHandler(props.getProcessing().getMaxExtractedChars());
    Metadata md = new Metadata();
    md.set(TikaCoreProperties.RESOURCE_NAME_KEY, ctx.originalFilename());
    boolean truncated = false;
    try (InputStream in = storage.port().open(ctx.bucket(), ctx.objectKey())) {
      parser.parse(in, handler, md, new ParseContext());
    } catch (Exception e) {
      if (WriteLimitReachedException.isWriteLimitReached(e)) {
        truncated = true;
      } else {
        throw e;
      }
    }
    String text = handler.toString().replace('\u0000', ' ').strip();
    Map<String, Object> meta = new LinkedHashMap<>();
    for (String key : new String[] {"dc:title", "dc:creator", "xmpTPg:NPages", "meta:page-count", "Content-Type",
        "dcterms:created", "dcterms:modified", "tiff:ImageWidth", "tiff:ImageLength", "xmpDM:duration", "language"}) {
      String v = md.get(key);
      if (v != null) {
        meta.put(key, v.length() > 500 ? v.substring(0, 500) : v);
      }
    }
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("textLength", text.length());
    data.put("truncated", truncated);
    data.put("metadata", meta);
    return Outcome.done(new Result(text, meta), data);
  }

  @Override
  protected void commit(JobContext ctx, Result r) {
    if (r.text().isEmpty()) {
      return;
    }
    jdbc.update("INSERT INTO document_text (version_id, tenant_id, source, content) VALUES (?, ?, 'TIKA', ?) "
        + "ON CONFLICT (version_id) DO UPDATE SET content = EXCLUDED.content, source = 'TIKA', extracted_at = NOW()",
        ctx.versionId(), ctx.tenantId(), r.text());
  }
}

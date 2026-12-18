package com.bprr.ecm.processing.workers;

import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.events.DomainEvent;
import com.bprr.ecm.events.OutboxService;
import com.bprr.ecm.events.Topics;
import com.bprr.ecm.processing.application.JobContext;
import com.bprr.ecm.processing.application.JobStore;
import com.bprr.ecm.processing.application.JobWorker;
import com.bprr.ecm.processing.infrastructure.ExternalTool;
import com.bprr.ecm.processing.infrastructure.TempFiles;
import com.bprr.ecm.storage.application.StorageService;
import io.micrometer.core.instrument.MeterRegistry;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** OCR with Tesseract for images and scanned PDFs (rasterized with PDFBox). */
@Component
public class OcrWorker extends JobWorker<String> {
  private static final int MAX_PDF_PAGES = 50;

  private final StorageService storage;
  private final ExternalTool tools;

  public OcrWorker(JobStore jobs, OutboxService outbox, JdbcTemplate jdbc, EcmProperties props,
                   PlatformTransactionManager tm, MeterRegistry meters, StorageService storage, ExternalTool tools) {
    super(jobs, outbox, jdbc, props, tm, meters);
    this.storage = storage;
    this.tools = tools;
  }

  @Override
  public String consumerName() {
    return "ocr-worker";
  }

  @Override
  protected String jobType(DomainEvent event) {
    return "OCR";
  }

  @Override
  protected String requestTopic() {
    return Topics.OCR_REQUESTED;
  }

  @Override
  protected String completedTopic() {
    return Topics.OCR_COMPLETED;
  }

  @Override
  protected Outcome<String> execute(JobContext ctx) throws Exception {
    String cmd = props.getProcessing().getTesseractCommand();
    if (!props.getProcessing().isOcrEnabled() || !tools.isAvailable(cmd)) {
      return Outcome.skip("Tesseract OCR is not available");
    }
    StringBuilder text = new StringBuilder();
    try (TempFiles tmp = new TempFiles()) {
      Path src = tmp.write("source", storage.port().open(ctx.bucket(), ctx.objectKey()));
      if ("application/pdf".equals(ctx.mimeType())) {
        try (PDDocument pdf = Loader.loadPDF(src.toFile())) {
          PDFRenderer renderer = new PDFRenderer(pdf);
          int pages = Math.min(pdf.getNumberOfPages(), MAX_PDF_PAGES);
          for (int i = 0; i < pages; i++) {
            BufferedImage img = renderer.renderImageWithDPI(i, 200, ImageType.GRAY);
            Path page = tmp.dir().resolve("page-" + i + ".png");
            ImageIO.write(img, "png", page.toFile());
            text.append(ocr(cmd, page)).append('\n');
          }
        }
      } else {
        text.append(ocr(cmd, src));
      }
    }
    String result = text.toString().strip();
    int max = props.getProcessing().getMaxExtractedChars();
    if (result.length() > max) {
      result = result.substring(0, max);
    }
    return Outcome.done(result, Map.of("textLength", result.length()));
  }

  private String ocr(String cmd, Path image) throws Exception {
    ExternalTool.Result r = tools.run(List.of(cmd, image.toString(), "stdout"), image.getParent().toFile(),
        props.getProcessing().getToolTimeout());
    if (!r.ok()) {
      throw new IllegalStateException("tesseract failed: " + r.stderr());
    }
    return r.stdout();
  }

  @Override
  protected void commit(JobContext ctx, String text) {
    if (text.isBlank()) {
      return;
    }
    jdbc.update("INSERT INTO document_text (version_id, tenant_id, source, content) VALUES (?, ?, 'OCR', ?) "
        + "ON CONFLICT (version_id) DO UPDATE SET content = CASE WHEN length(document_text.content) < length(EXCLUDED.content) "
        + "THEN EXCLUDED.content ELSE document_text.content END, source = 'OCR', extracted_at = NOW()",
        ctx.versionId(), ctx.tenantId(), text);
  }
}

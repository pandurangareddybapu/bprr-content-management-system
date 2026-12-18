package com.bprr.ecm.processing.workers;

import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.common.util.Ids;
import com.bprr.ecm.events.DomainEvent;
import com.bprr.ecm.events.OutboxService;
import com.bprr.ecm.events.Topics;
import com.bprr.ecm.processing.application.JobContext;
import com.bprr.ecm.processing.application.JobStore;
import com.bprr.ecm.processing.application.JobWorker;
import com.bprr.ecm.processing.infrastructure.ExternalTool;
import com.bprr.ecm.processing.infrastructure.TempFiles;
import com.bprr.ecm.storage.application.StorageService;
import com.bprr.ecm.storage.domain.StorageObject;
import io.micrometer.core.instrument.MeterRegistry;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Derivative generation: thumbnails (images via ImageIO, PDFs via PDFBox, video
 * frames via FFmpeg), browser-friendly audio/video renditions (FFmpeg) and PDF
 * previews of office documents (LibreOffice, when installed). The job type
 * (THUMBNAIL, TRANSCODE, PREVIEW) is carried in the request event.
 */
@Component
public class MediaWorker extends JobWorker<MediaWorker.Rendition> {

  public record Rendition(String kind, String area, String key, String mimeType, long size) {}

  private final StorageService storage;
  private final ExternalTool tools;

  public MediaWorker(JobStore jobs, OutboxService outbox, JdbcTemplate jdbc, EcmProperties props,
                     PlatformTransactionManager tm, MeterRegistry meters, StorageService storage, ExternalTool tools) {
    super(jobs, outbox, jdbc, props, tm, meters);
    this.storage = storage;
    this.tools = tools;
  }

  @Override
  public String consumerName() {
    return "media-worker";
  }

  @Override
  protected String jobType(DomainEvent event) {
    String t = event.str("jobType");
    return t == null ? "THUMBNAIL" : t;
  }

  @Override
  protected String requestTopic() {
    return Topics.MEDIA_REQUESTED;
  }

  @Override
  protected String completedTopic() {
    return Topics.MEDIA_COMPLETED;
  }

  @Override
  protected Outcome<Rendition> execute(JobContext ctx) throws Exception {
    String type = ctx.job().jobType();
    try (TempFiles tmp = new TempFiles()) {
      return switch (type) {
        case "THUMBNAIL" -> thumbnail(ctx, tmp);
        case "TRANSCODE" -> transcode(ctx, tmp);
        case "PREVIEW" -> preview(ctx, tmp);
        default -> Outcome.skip("Unsupported media job " + type);
      };
    }
  }

  private Outcome<Rendition> thumbnail(JobContext ctx, TempFiles tmp) throws Exception {
    BufferedImage source;
    String mime = ctx.mimeType() == null ? "" : ctx.mimeType();
    if (mime.startsWith("image/")) {
      if (ctx.sizeBytes() > 200L * 1024 * 1024) {
        return Outcome.skip("Image too large for in-process thumbnailing");
      }
      try (InputStream in = storage.port().open(ctx.bucket(), ctx.objectKey())) {
        source = ImageIO.read(in);
      }
      if (source == null) {
        return Outcome.skip("Image format not supported by ImageIO");
      }
    } else if (mime.equals("application/pdf")) {
      Path src = tmp.write("source.pdf", storage.port().open(ctx.bucket(), ctx.objectKey()));
      try (PDDocument pdf = Loader.loadPDF(src.toFile())) {
        if (pdf.getNumberOfPages() == 0) {
          return Outcome.skip("Empty PDF");
        }
        source = new PDFRenderer(pdf).renderImageWithDPI(0, 72);
      }
    } else if (mime.startsWith("video/")) {
      String ffmpeg = props.getProcessing().getFfmpegCommand();
      if (!props.getProcessing().isMediaEnabled() || !tools.isAvailable(ffmpeg)) {
        return Outcome.skip("FFmpeg is not available");
      }
      Path src = tmp.write("source", storage.port().open(ctx.bucket(), ctx.objectKey()));
      Path out = tmp.dir().resolve("frame.png");
      ExternalTool.Result r = tools.run(List.of(ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error", "-ss", "1",
          "-i", src.toString(), "-frames:v", "1", "-y", out.toString()), tmp.dir().toFile(),
          props.getProcessing().getToolTimeout());
      if (!r.ok() || !Files.exists(out)) {
        throw new IllegalStateException("ffmpeg thumbnail failed: " + r.stderr());
      }
      source = ImageIO.read(out.toFile());
    } else {
      return Outcome.skip("No thumbnail renderer for " + mime);
    }
    BufferedImage thumb = scale(source, props.getProcessing().getThumbnailSize());
    Path out = tmp.dir().resolve("thumb.png");
    ImageIO.write(thumb, "png", out.toFile());
    return store(ctx, "THUMBNAIL", StorageService.Area.THUMBNAILS, "thumbnail.png", "image/png", out);
  }

  private Outcome<Rendition> transcode(JobContext ctx, TempFiles tmp) throws Exception {
    String ffmpeg = props.getProcessing().getFfmpegCommand();
    if (!props.getProcessing().isMediaEnabled() || !tools.isAvailable(ffmpeg)) {
      return Outcome.skip("FFmpeg is not available");
    }
    boolean video = ctx.mimeType() != null && ctx.mimeType().startsWith("video/");
    Path src = tmp.write("source", storage.port().open(ctx.bucket(), ctx.objectKey()));
    Path out = tmp.dir().resolve(video ? "stream.mp4" : "stream.mp3");
    List<String> cmd = new ArrayList<>(List.of(ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error", "-i",
        src.toString()));
    if (video) {
      cmd.addAll(List.of("-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-vf", "scale='min(1280,iw)':-2",
          "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart"));
    } else {
      cmd.addAll(List.of("-vn", "-c:a", "libmp3lame", "-b:a", "160k"));
    }
    cmd.addAll(List.of("-y", out.toString()));
    ExternalTool.Result r = tools.run(cmd, tmp.dir().toFile(), props.getProcessing().getToolTimeout());
    if (!r.ok()) {
      throw new IllegalStateException("ffmpeg transcode failed: " + r.stderr());
    }
    return store(ctx, "TRANSCODED", StorageService.Area.TRANSCODED, video ? "stream.mp4" : "stream.mp3",
        video ? "video/mp4" : "audio/mpeg", out);
  }

  private Outcome<Rendition> preview(JobContext ctx, TempFiles tmp) throws Exception {
    String soffice = "soffice";
    if (!tools.isAvailable(soffice)) {
      return Outcome.skip("LibreOffice is not available for document previews");
    }
    String name = "source" + extension(ctx.originalFilename());
    Path src = tmp.write(name, storage.port().open(ctx.bucket(), ctx.objectKey()));
    ExternalTool.Result r = tools.run(List.of(soffice, "--headless", "--norestore", "--convert-to", "pdf", "--outdir",
        tmp.dir().toString(), src.toString()), tmp.dir().toFile(), props.getProcessing().getToolTimeout());
    Path out = tmp.dir().resolve("source.pdf");
    if (!r.ok() || !Files.exists(out)) {
      throw new IllegalStateException("PDF conversion failed: " + r.stderr());
    }
    return store(ctx, "PREVIEW", StorageService.Area.PREVIEWS, "preview.pdf", "application/pdf", out);
  }

  private Outcome<Rendition> store(JobContext ctx, String kind, StorageService.Area area, String fileName,
                                   String mime, Path file) throws Exception {
    String key = storage.key(ctx.tenantId(), ctx.category(), ctx.documentId(), ctx.versionId(), fileName);
    long size = Files.size(file);
    try (InputStream in = Files.newInputStream(file)) {
      storage.port().put(storage.bucket(area), key, in, size, mime);
    }
    return Outcome.done(new Rendition(kind, area.name(), key, mime, size), Map.of("kind", kind, "size", size));
  }

  @Override
  protected void commit(JobContext ctx, Rendition r) {
    StorageObject o = storage.register(ctx.tenantId(), StorageService.Area.valueOf(r.area()), r.key(), r.size(),
        r.mimeType(), StorageObject.ACTIVE);
    jdbc.update("INSERT INTO document_renditions (id, tenant_id, version_id, kind, storage_object_id, mime_type) "
            + "VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (version_id, kind) DO UPDATE SET storage_object_id = EXCLUDED.storage_object_id, "
            + "mime_type = EXCLUDED.mime_type",
        Ids.newId(), ctx.tenantId(), ctx.versionId(), r.kind(), o.getId(), r.mimeType());
  }

  static BufferedImage scale(BufferedImage src, int max) {
    double ratio = Math.min(1.0, (double) max / Math.max(src.getWidth(), src.getHeight()));
    int w = Math.max(1, (int) Math.round(src.getWidth() * ratio));
    int h = Math.max(1, (int) Math.round(src.getHeight() * ratio));
    BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = out.createGraphics();
    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
    g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
    g.setColor(java.awt.Color.WHITE);
    g.fillRect(0, 0, w, h);
    g.drawImage(src, 0, 0, w, h, null);
    g.dispose();
    return out;
  }

  private static String extension(String fileName) {
    int dot = fileName.lastIndexOf('.');
    String ext = dot >= 0 ? fileName.substring(dot).toLowerCase() : "";
    return ext.matches("\\.[a-z0-9]{1,8}") ? ext : "";
  }
}

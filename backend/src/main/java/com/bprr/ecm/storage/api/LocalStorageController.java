package com.bprr.ecm.storage.api;

import com.bprr.ecm.storage.infrastructure.LocalStorageAdapter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Serves signed URLs issued by {@link LocalStorageAdapter}: direct part/object
 * uploads and range-capable downloads. The HMAC signature and expiry are the
 * only credential, mirroring S3 presigned URLs.
 */
@RestController
@RequestMapping("/storage/v1")
@ConditionalOnProperty(prefix = "ecm.storage", name = "provider", havingValue = "local", matchIfMissing = true)
public class LocalStorageController {

  private static final String ETAG = "ETag";
  private final LocalStorageAdapter storage;

  public LocalStorageController(LocalStorageAdapter storage) {
    this.storage = storage;
  }

  @PutMapping("/object")
  public void upload(@RequestParam String op, @RequestParam("b") String bucket, @RequestParam("k") String key,
                     @RequestParam long exp, @RequestParam String sig,
                     @RequestParam(name = "u", required = false) String uploadId,
                     @RequestParam(name = "p", defaultValue = "0") int part,
                     HttpServletRequest request, HttpServletResponse response) throws IOException {
    if (!storage.verify(op, bucket, key, uploadId, part, exp, null, false, null, sig)) {
      response.sendError(403, "Invalid or expired signature");
      return;
    }
    try (InputStream in = request.getInputStream()) {
      if ("part".equals(op)) {
        String etag = storage.writePart(uploadId, part, in);
        response.setHeader(ETAG, "\"" + etag + "\"");
      } else if ("put".equals(op)) {
        storage.put(bucket, key, in, request.getContentLengthLong(), request.getContentType());
        response.setHeader(ETAG, "\"local\"");
      } else {
        response.sendError(400, "Unsupported operation");
        return;
      }
    }
    response.setStatus(200);
  }

  @GetMapping("/object")
  public void download(@RequestParam String op, @RequestParam("b") String bucket, @RequestParam("k") String key,
                       @RequestParam long exp, @RequestParam String sig,
                       @RequestParam(name = "fn", required = false) String fileName,
                       @RequestParam(name = "inline", defaultValue = "false") boolean inline,
                       @RequestParam(name = "ct", required = false) String contentType,
                       @RequestParam(name = "u", required = false) String uploadId,
                       @RequestParam(name = "p", defaultValue = "0") int part,
                       HttpServletRequest request, HttpServletResponse response) throws IOException {
    if (!"get".equals(op) || !storage.verify(op, bucket, key, uploadId, part, exp, fileName, inline, contentType, sig)) {
      response.sendError(403, "Invalid or expired signature");
      return;
    }
    Path path = storage.objectPath(bucket, key);
    if (!Files.isRegularFile(path)) {
      response.sendError(404);
      return;
    }
    long size = Files.size(path);
    long start = 0;
    long end = size - 1;
    String range = request.getHeader(HttpHeaders.RANGE);
    boolean partial = false;
    if (range != null && range.startsWith("bytes=") && !range.contains(",")) {
      String[] r = range.substring(6).split("-", 2);
      try {
        if (r[0].isEmpty()) {
          long suffix = Long.parseLong(r[1]);
          start = Math.max(0, size - suffix);
        } else {
          start = Long.parseLong(r[0]);
          if (r.length > 1 && !r[1].isEmpty()) {
            end = Math.min(Long.parseLong(r[1]), size - 1);
          }
        }
      } catch (NumberFormatException e) {
        response.sendError(416);
        return;
      }
      if (start > end || start >= size) {
        response.setHeader(HttpHeaders.CONTENT_RANGE, "bytes */" + size);
        response.sendError(416);
        return;
      }
      partial = true;
    }
    response.setHeader(HttpHeaders.ACCEPT_RANGES, "bytes");
    response.setHeader("X-Content-Type-Options", "nosniff");
    response.setHeader(HttpHeaders.CACHE_CONTROL, "private, max-age=60");
    response.setContentType(contentType != null ? contentType : "application/octet-stream");
    if (fileName != null) {
      response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
          (inline ? ContentDisposition.inline() : ContentDisposition.attachment())
              .filename(fileName, java.nio.charset.StandardCharsets.UTF_8).build().toString());
    }
    long length = end - start + 1;
    if (partial) {
      response.setStatus(206);
      response.setHeader(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + size);
    }
    response.setContentLengthLong(length);
    try (FileChannel ch = FileChannel.open(path, StandardOpenOption.READ);
         OutputStream out = response.getOutputStream()) {
      ch.position(start);
      InputStream in = Channels.newInputStream(ch);
      byte[] buf = new byte[64 * 1024];
      long remaining = length;
      while (remaining > 0) {
        int n = in.read(buf, 0, (int) Math.min(buf.length, remaining));
        if (n < 0) {
          break;
        }
        out.write(buf, 0, n);
        remaining -= n;
      }
    }
  }
}

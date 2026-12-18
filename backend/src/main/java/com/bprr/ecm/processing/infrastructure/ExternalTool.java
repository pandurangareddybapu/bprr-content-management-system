package com.bprr.ecm.processing.infrastructure;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * Runs isolated external tools (FFmpeg, Tesseract, LibreOffice) with a time
 * limit and bounded output. Parsers run out-of-process so a crafted file cannot
 * take down the service; production deployments should additionally sandbox
 * worker pods (seccomp, read-only FS, no egress).
 */
@Component
public class ExternalTool {

  public record Result(int exitCode, String stdout, String stderr) {
    public boolean ok() {
      return exitCode == 0;
    }
  }

  private final ConcurrentHashMap<String, Boolean> available = new ConcurrentHashMap<>();

  public boolean isAvailable(String command) {
    return available.computeIfAbsent(command, c -> {
      try {
        Process p = new ProcessBuilder(c, "-version").redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        boolean done = p.waitFor(10, TimeUnit.SECONDS);
        if (!done) {
          p.destroyForcibly();
        }
        return true;
      } catch (Exception e) {
        try {
          Process p = new ProcessBuilder(c, "--version").redirectErrorStream(true).start();
          p.getInputStream().readAllBytes();
          p.waitFor(10, TimeUnit.SECONDS);
          return true;
        } catch (Exception e2) {
          return false;
        }
      }
    });
  }

  public Result run(List<String> command, File workDir, Duration timeout) throws IOException, InterruptedException {
    ProcessBuilder pb = new ProcessBuilder(command);
    if (workDir != null) {
      pb.directory(workDir);
    }
    pb.environment().clear();
    pb.environment().put("PATH", System.getenv().getOrDefault("PATH", "/usr/bin:/bin"));
    pb.environment().put("OMP_THREAD_LIMIT", "1");
    Process p = pb.start();
    p.getOutputStream().close();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ByteArrayOutputStream err = new ByteArrayOutputStream();
    Thread tOut = pump(p.getInputStream(), out, 16 * 1024 * 1024);
    Thread tErr = pump(p.getErrorStream(), err, 256 * 1024);
    if (!p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
      p.destroyForcibly();
      throw new IOException("Tool timed out after " + timeout + ": " + command.get(0));
    }
    tOut.join(5000);
    tErr.join(5000);
    return new Result(p.exitValue(), out.toString(java.nio.charset.StandardCharsets.UTF_8),
        err.toString(java.nio.charset.StandardCharsets.UTF_8));
  }

  private static Thread pump(InputStream in, ByteArrayOutputStream sink, int limit) {
    Thread t = new Thread(() -> {
      byte[] buf = new byte[8192];
      try (in) {
        int n;
        while ((n = in.read(buf)) > 0) {
          if (sink.size() < limit) {
            sink.write(buf, 0, Math.min(n, limit - sink.size()));
          }
        }
      } catch (IOException ignored) {
        // process ended
      }
    }, "tool-pump");
    t.setDaemon(true);
    t.start();
    return t;
  }
}

package com.bprr.ecm.processing.infrastructure;

import com.bprr.ecm.common.config.EcmProperties;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.springframework.stereotype.Component;

/** Minimal clamd client using the INSTREAM protocol over TCP. */
@Component
public class ClamAvClient {

  public record ScanResult(boolean clean, String signature) {}

  private final EcmProperties props;

  public ClamAvClient(EcmProperties props) {
    this.props = props;
  }

  public boolean enabled() {
    return props.getProcessing().isClamavEnabled();
  }

  public ScanResult scan(InputStream data) throws IOException {
    EcmProperties.Processing p = props.getProcessing();
    try (Socket socket = new Socket()) {
      socket.connect(new InetSocketAddress(p.getClamavHost(), p.getClamavPort()), 5000);
      socket.setSoTimeout((int) p.getToolTimeout().toMillis());
      DataOutputStream out = new DataOutputStream(socket.getOutputStream());
      out.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
      byte[] buf = new byte[64 * 1024];
      int n;
      while ((n = data.read(buf)) > 0) {
        out.writeInt(n);
        out.write(buf, 0, n);
      }
      out.writeInt(0);
      out.flush();
      String reply = new String(socket.getInputStream().readAllBytes(), StandardCharsets.US_ASCII).trim();
      reply = reply.replace("\0", "");
      if (reply.endsWith("OK")) {
        return new ScanResult(true, null);
      }
      if (reply.endsWith("FOUND")) {
        String sig = reply.replace("stream:", "").replace("FOUND", "").trim();
        return new ScanResult(false, sig);
      }
      throw new IOException("Unexpected clamd reply: " + reply);
    }
  }
}

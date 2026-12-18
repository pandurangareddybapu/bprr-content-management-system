package com.bprr.ecm.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.storage.application.StoragePort;
import com.bprr.ecm.storage.infrastructure.LocalStorageAdapter;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.util.UriComponentsBuilder;

class LocalStorageAdapterTest {

  @TempDir
  Path dir;

  private LocalStorageAdapter adapter() {
    EcmProperties props = new EcmProperties();
    props.getStorage().setLocalRoot(dir.toString());
    return new LocalStorageAdapter(props);
  }

  @Test
  void multipartUploadAssemblesPartsInOrder() throws Exception {
    LocalStorageAdapter s = adapter();
    s.ensureBucket("company-staging");
    String id = s.initMultipart("company-staging", "t/doc/v/original", "text/plain");
    String e2 = s.writePart(id, 2, new ByteArrayInputStream("world".getBytes(StandardCharsets.UTF_8)));
    String e1 = s.writePart(id, 1, new ByteArrayInputStream("hello ".getBytes(StandardCharsets.UTF_8)));
    assertThat(s.listParts("company-staging", "t/doc/v/original", id)).extracting(StoragePort.PartInfo::partNumber)
        .containsExactly(1, 2);
    s.completeMultipart("company-staging", "t/doc/v/original", id,
        List.of(new StoragePort.CompletedPart(2, e2), new StoragePort.CompletedPart(1, e1)));
    assertThat(new String(s.open("company-staging", "t/doc/v/original").readAllBytes(), StandardCharsets.UTF_8))
        .isEqualTo("hello world");
    assertThat(s.stat("company-staging", "t/doc/v/original").size()).isEqualTo(11);
  }

  @Test
  void etagMismatchIsRejected() throws Exception {
    LocalStorageAdapter s = adapter();
    String id = s.initMultipart("company-staging", "k", "text/plain");
    s.writePart(id, 1, new ByteArrayInputStream(new byte[] {1, 2, 3}));
    assertThatThrownBy(() -> s.completeMultipart("company-staging", "k", id,
        List.of(new StoragePort.CompletedPart(1, "\"deadbeef\"")))).hasMessageContaining("ETag");
  }

  @Test
  void signedUrlsVerifyAndExpire() {
    LocalStorageAdapter s = adapter();
    URI uri = s.presignGet("company-originals", "a/b", Duration.ofMinutes(5),
        new StoragePort.Download("x.pdf", "application/pdf", true));
    var q = UriComponentsBuilder.fromUri(uri).build(true).getQueryParams();
    long exp = Long.parseLong(q.getFirst("exp"));
    String sig = q.getFirst("sig");
    assertThat(s.verify("get", "company-originals", "a/b", null, 0, exp, "x.pdf", true, "application/pdf", sig)).isTrue();
    assertThat(s.verify("get", "company-originals", "a/c", null, 0, exp, "x.pdf", true, "application/pdf", sig)).isFalse();
    assertThat(s.verify("get", "company-originals", "a/b", null, 0, exp, "x.pdf", false, "application/pdf", sig)).isFalse();
    assertThat(s.verify("get", "company-originals", "a/b", null, 0, 1, "x.pdf", true, "application/pdf", sig)).isFalse();
  }

  @Test
  void pathTraversalIsRejected() {
    LocalStorageAdapter s = adapter();
    assertThatThrownBy(() -> s.objectPath("company-originals", "../../etc/passwd"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> s.objectPath("../x", "k")).isInstanceOf(IllegalArgumentException.class);
  }
}

package com.bprr.ecm.processing.workers;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SecurityScanWorkerTest {

  @Test
  void magicBytesWinOverClientDeclaration() {
    assertThat(SecurityScanWorker.effectiveMime("text/plain", "application/pdf")).isEqualTo("application/pdf");
    assertThat(SecurityScanWorker.effectiveMime("image/png", "application/x-msdownload")).isEqualTo("application/x-msdownload");
  }

  @Test
  void genericDetectionsKeepSpecificDeclarations() {
    assertThat(SecurityScanWorker.effectiveMime("text/csv", "text/plain")).isEqualTo("text/csv");
    assertThat(SecurityScanWorker.effectiveMime(
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/zip"))
        .isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
    assertThat(SecurityScanWorker.effectiveMime("video/mp4", "application/octet-stream")).isEqualTo("video/mp4");
  }
}

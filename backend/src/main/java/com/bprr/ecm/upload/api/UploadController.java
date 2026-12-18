package com.bprr.ecm.upload.api;

import com.bprr.ecm.storage.application.StoragePort;
import com.bprr.ecm.upload.application.UploadService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class UploadController {

  public record InitiateRequest(UUID folderId, UUID documentId, @NotBlank String fileName, String mimeType,
                                @Positive long sizeBytes, String checksumSha256, String comment, Boolean checkin,
                                Map<String, Object> metadata, List<String> tags) {}
  public record PartsRequest(List<Integer> partNumbers) {}
  public record CompleteRequest(List<StoragePort.CompletedPart> parts) {}
  public record VersionUploadRequest(@NotBlank String fileName, String mimeType, @Positive long sizeBytes,
                                     String checksumSha256, String comment, Boolean checkin) {}

  private final UploadService uploads;

  public UploadController(UploadService uploads) {
    this.uploads = uploads;
  }

  @PostMapping("/uploads")
  @ResponseStatus(HttpStatus.CREATED)
  public UploadService.UploadView initiate(@Valid @RequestBody InitiateRequest r) {
    return uploads.initiate(new UploadService.InitiateCommand(r.folderId(), r.documentId(), r.fileName(), r.mimeType(),
        r.sizeBytes(), r.checksumSha256(), r.comment(), Boolean.TRUE.equals(r.checkin()), r.metadata(), r.tags()));
  }

  /** Starts an upload of a new version of an existing document. */
  @PostMapping("/documents/{id}/versions")
  @ResponseStatus(HttpStatus.CREATED)
  public UploadService.UploadView newVersion(@PathVariable UUID id, @Valid @RequestBody VersionUploadRequest r) {
    return uploads.initiate(new UploadService.InitiateCommand(null, id, r.fileName(), r.mimeType(), r.sizeBytes(),
        r.checksumSha256(), r.comment(), Boolean.TRUE.equals(r.checkin()), null, null));
  }

  @GetMapping("/uploads")
  public List<UploadService.UploadView> mine() {
    return uploads.mine();
  }

  @GetMapping("/uploads/{id}")
  public UploadService.UploadView get(@PathVariable UUID id) {
    return uploads.get(id);
  }

  /** Returns short-lived presigned URLs for the requested parts (all parts, up to 100, when omitted). */
  @PostMapping("/uploads/{id}/parts")
  public List<UploadService.PartUrl> parts(@PathVariable UUID id, @RequestBody(required = false) PartsRequest r) {
    return uploads.partUrls(id, r == null ? null : r.partNumbers());
  }

  @PostMapping("/uploads/{id}/complete")
  public UploadService.CompleteResult complete(@PathVariable UUID id, @RequestBody(required = false) CompleteRequest r) {
    return uploads.complete(id, r == null ? null : r.parts());
  }

  @PostMapping("/uploads/{id}/abort")
  public UploadService.UploadView abort(@PathVariable UUID id) {
    return uploads.abort(id);
  }
}

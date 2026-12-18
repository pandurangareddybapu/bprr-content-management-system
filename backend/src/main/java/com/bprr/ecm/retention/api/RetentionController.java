package com.bprr.ecm.retention.api;

import com.bprr.ecm.retention.application.RetentionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class RetentionController {

  public record PolicyRequest(@NotBlank String name, String description, int retentionDays, String triggerEvent,
                              @NotBlank String disposition) {}
  public record ApplyRequest(List<UUID> documentIds, UUID folderId) {}
  public record HoldRequest(@NotBlank String name, String reason, String matterRef) {}
  public record HoldDocumentsRequest(@NotNull List<UUID> documentIds) {}

  private final RetentionService retention;

  public RetentionController(RetentionService retention) {
    this.retention = retention;
  }

  @GetMapping("/retention-policies")
  public List<RetentionService.PolicyView> policies() {
    return retention.policies();
  }

  @PostMapping("/retention-policies")
  @ResponseStatus(HttpStatus.CREATED)
  public RetentionService.PolicyView create(@Valid @RequestBody PolicyRequest r) {
    return retention.savePolicy(null, r.name(), r.description(), r.retentionDays(),
        r.triggerEvent() == null ? "CREATED" : r.triggerEvent(), r.disposition());
  }

  @PutMapping("/retention-policies/{id}")
  public RetentionService.PolicyView update(@PathVariable UUID id, @Valid @RequestBody PolicyRequest r) {
    return retention.savePolicy(id, r.name(), r.description(), r.retentionDays(),
        r.triggerEvent() == null ? "CREATED" : r.triggerEvent(), r.disposition());
  }

  @PostMapping("/retention-policies/{id}/apply")
  public Map<String, Integer> apply(@PathVariable UUID id, @RequestBody ApplyRequest r) {
    return Map.of("applied", retention.apply(id, r.documentIds(), r.folderId()));
  }

  @DeleteMapping("/documents/{id}/retention")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void clear(@PathVariable UUID id) {
    retention.clearRetention(id);
  }

  @PostMapping("/retention/run")
  public RetentionService.RunResult run() {
    return retention.runForCurrentTenant();
  }

  @GetMapping("/legal-holds")
  public List<RetentionService.HoldView> holds() {
    return retention.holds();
  }

  @PostMapping("/legal-holds")
  @ResponseStatus(HttpStatus.CREATED)
  public RetentionService.HoldView createHold(@Valid @RequestBody HoldRequest r) {
    return retention.createHold(r.name(), r.reason(), r.matterRef());
  }

  @GetMapping("/legal-holds/{id}/documents")
  public List<RetentionService.HoldDocument> holdDocuments(@PathVariable UUID id) {
    return retention.holdDocuments(id);
  }

  @PostMapping("/legal-holds/{id}/documents")
  public Map<String, Integer> addDocuments(@PathVariable UUID id, @Valid @RequestBody HoldDocumentsRequest r) {
    return Map.of("added", retention.addToHold(id, r.documentIds()));
  }

  @DeleteMapping("/legal-holds/{id}/documents/{documentId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void removeDocument(@PathVariable UUID id, @PathVariable UUID documentId) {
    retention.removeFromHold(id, documentId);
  }

  @PostMapping("/legal-holds/{id}/release")
  public RetentionService.HoldView release(@PathVariable UUID id) {
    return retention.release(id);
  }
}

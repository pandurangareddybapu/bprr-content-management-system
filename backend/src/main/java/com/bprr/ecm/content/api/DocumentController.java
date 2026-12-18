package com.bprr.ecm.content.api;

import com.bprr.ecm.access.application.AclService;
import com.bprr.ecm.common.api.ApiException;
import com.bprr.ecm.common.api.PageResponse;
import com.bprr.ecm.content.application.ContentViews.AccessUrl;
import com.bprr.ecm.content.application.ContentViews.CommentView;
import com.bprr.ecm.content.application.ContentViews.DocumentDetail;
import com.bprr.ecm.content.application.ContentViews.DocumentSummary;
import com.bprr.ecm.content.application.ContentViews.VersionView;
import com.bprr.ecm.content.application.DocumentQueryService;
import com.bprr.ecm.content.application.DocumentService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/documents")
public class DocumentController {

  public record UpdateDocumentRequest(String name, String description, List<String> tags, UUID metadataSchemaId,
                                      Map<String, Object> metadata, UUID departmentId) {}
  public record MoveRequest(UUID targetFolderId) {}
  public record RestoreVersionRequest(@NotNull UUID versionId, String comment) {}
  public record CommentRequest(@NotBlank String body, Integer page) {}
  public record AclRequest(boolean inheritAcl, @NotNull List<AclService.AclEntryInput> entries) {}

  private final DocumentService documents;
  private final DocumentQueryService queries;

  public DocumentController(DocumentService documents, DocumentQueryService queries) {
    this.documents = documents;
    this.queries = queries;
  }

  /**
   * Lists documents. {@code view}: mine | shared | recent | trash | media | department | all.
   * Cursor-paginated; {@code sort}: name | updated | created | size.
   */
  @GetMapping
  public PageResponse<DocumentSummary> list(@RequestParam(defaultValue = "recent") String view,
                                            @RequestParam(required = false) String category,
                                            @RequestParam(required = false) UUID departmentId,
                                            @RequestParam(required = false) String sort,
                                            @RequestParam(required = false) String cursor,
                                            @RequestParam(required = false) Integer limit) {
    DocumentQueryService.Scope scope;
    try {
      scope = DocumentQueryService.Scope.valueOf(view.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw ApiException.badRequest("INVALID_VIEW", "Unknown view " + view);
    }
    if (scope == DocumentQueryService.Scope.ROOT || scope == DocumentQueryService.Scope.FOLDER) {
      throw ApiException.badRequest("INVALID_VIEW", "Use /folders/{id}/children for folder listings");
    }
    DocumentQueryService.Page page = queries.list(new DocumentQueryService.Filter(scope, null,
        category == null ? null : category.toUpperCase(Locale.ROOT), departmentId, sort), cursor, limit);
    return PageResponse.of(page.items(), page.nextCursor());
  }

  @GetMapping("/{id}")
  public ResponseEntity<DocumentDetail> get(@PathVariable UUID id) {
    DocumentDetail d = documents.get(id);
    return ResponseEntity.ok().header(HttpHeaders.ETAG, d.etag()).body(d);
  }

  @PatchMapping("/{id}")
  public ResponseEntity<DocumentDetail> update(@PathVariable UUID id,
                                               @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                               @RequestBody UpdateDocumentRequest r) {
    DocumentDetail d = documents.update(id, ifMatch, new DocumentService.UpdateCommand(r.name(), r.description(), r.tags(),
        r.metadataSchemaId(), r.metadata(), r.departmentId()));
    return ResponseEntity.ok().header(HttpHeaders.ETAG, d.etag()).body(d);
  }

  /** Moves to the trash; {@code ?permanent=true} purges a trashed document. */
  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean permanent) {
    if (permanent) {
      documents.purge(id);
    } else {
      documents.softDelete(id);
    }
  }

  @PostMapping("/{id}/undelete")
  public DocumentDetail undelete(@PathVariable UUID id) {
    return documents.undelete(id);
  }

  @PostMapping("/{id}/move")
  public DocumentDetail move(@PathVariable UUID id, @RequestBody MoveRequest r) {
    return documents.move(id, r.targetFolderId());
  }

  @PostMapping("/{id}/checkout")
  public DocumentDetail checkout(@PathVariable UUID id) {
    return documents.checkOut(id);
  }

  @PostMapping("/{id}/checkin")
  public DocumentDetail checkin(@PathVariable UUID id) {
    return documents.checkIn(id);
  }

  @GetMapping("/{id}/versions")
  public List<VersionView> versions(@PathVariable UUID id) {
    return documents.versions(id);
  }

  /** Restores a previous version by creating a new immutable version that references it. */
  @PostMapping("/{id}/restore")
  public DocumentDetail restore(@PathVariable UUID id, @Valid @RequestBody RestoreVersionRequest r) {
    return documents.restoreVersion(id, r.versionId(), r.comment());
  }

  /** Short-lived signed URL; {@code ?redirect=true} answers 302 for direct browser navigation. */
  @GetMapping("/{id}/download")
  public ResponseEntity<AccessUrl> download(@PathVariable UUID id, @RequestParam(required = false) UUID versionId,
                                            @RequestParam(defaultValue = "false") boolean redirect) {
    return respond(documents.download(id, versionId), redirect);
  }

  @GetMapping("/{id}/preview")
  public ResponseEntity<AccessUrl> preview(@PathVariable UUID id, @RequestParam(required = false) UUID versionId,
                                           @RequestParam(defaultValue = "false") boolean redirect) {
    return respond(documents.preview(id, versionId), redirect);
  }

  @GetMapping("/{id}/thumbnail")
  public ResponseEntity<AccessUrl> thumbnail(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean redirect) {
    return respond(documents.thumbnail(id), redirect);
  }

  @GetMapping("/{id}/text")
  public Map<String, String> text(@PathVariable UUID id) {
    return Map.of("text", documents.extractedText(id));
  }

  @GetMapping("/{id}/acl")
  public AclService.AclView acl(@PathVariable UUID id) {
    return documents.getAcl(id);
  }

  @PutMapping("/{id}/acl")
  public AclService.AclView setAcl(@PathVariable UUID id, @Valid @RequestBody AclRequest r) {
    return documents.setAcl(id, r.inheritAcl(), r.entries());
  }

  @GetMapping("/{id}/comments")
  public List<CommentView> comments(@PathVariable UUID id) {
    return documents.comments(id);
  }

  @PostMapping("/{id}/comments")
  @ResponseStatus(HttpStatus.CREATED)
  public CommentView comment(@PathVariable UUID id, @Valid @RequestBody CommentRequest r) {
    return documents.addComment(id, r.body(), r.page());
  }

  private static ResponseEntity<AccessUrl> respond(AccessUrl url, boolean redirect) {
    if (redirect) {
      return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(url.url()))
          .header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(url);
  }
}

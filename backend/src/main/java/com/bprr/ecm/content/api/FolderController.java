package com.bprr.ecm.content.api;

import com.bprr.ecm.access.application.AclService;
import com.bprr.ecm.content.application.ContentViews.FolderListing;
import com.bprr.ecm.content.application.ContentViews.FolderView;
import com.bprr.ecm.content.application.FolderService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/folders")
public class FolderController {

  public record CreateFolderRequest(UUID parentId, @NotBlank String name, UUID departmentId) {}
  public record UpdateFolderRequest(String name, UUID departmentId) {}
  public record MoveRequest(UUID targetFolderId) {}
  public record AclRequest(boolean inheritAcl, @NotNull List<AclService.AclEntryInput> entries) {}

  private final FolderService folders;

  public FolderController(FolderService folders) {
    this.folders = folders;
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public FolderView create(@Valid @RequestBody CreateFolderRequest r) {
    return folders.create(r.parentId(), r.name(), r.departmentId());
  }

  /** {@code id} may be {@code root} for the tenant's top level. */
  @GetMapping("/{id}")
  public FolderView get(@PathVariable UUID id) {
    return folders.get(id);
  }

  @GetMapping("/{id}/children")
  public FolderListing children(@PathVariable String id, @RequestParam(required = false) String cursor,
                                @RequestParam(required = false) Integer limit,
                                @RequestParam(required = false) String sort) {
    UUID folderId = "root".equals(id) ? null : UUID.fromString(id);
    return folders.children(folderId, cursor, limit, sort);
  }

  @PatchMapping("/{id}")
  public FolderView update(@PathVariable UUID id, @RequestBody UpdateFolderRequest r) {
    return folders.update(id, r.name(), r.departmentId());
  }

  @PostMapping("/{id}/move")
  public FolderView move(@PathVariable UUID id, @RequestBody MoveRequest r) {
    return folders.move(id, r.targetFolderId());
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(@PathVariable UUID id) {
    folders.delete(id);
  }

  @GetMapping("/{id}/acl")
  public AclService.AclView acl(@PathVariable UUID id) {
    return folders.getAcl(id);
  }

  @PutMapping("/{id}/acl")
  public AclService.AclView setAcl(@PathVariable UUID id, @Valid @RequestBody AclRequest r) {
    return folders.setAcl(id, r.inheritAcl(), r.entries());
  }
}

package com.bprr.ecm.content.api;

import com.bprr.ecm.content.application.MetadataService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class MetadataController {

  public record SchemaRequest(@NotBlank String name, String description, @NotNull List<MetadataService.FieldDef> fields) {}

  private final MetadataService metadata;

  public MetadataController(MetadataService metadata) {
    this.metadata = metadata;
  }

  @GetMapping("/metadata-schemas")
  public List<MetadataService.SchemaView> schemas() {
    return metadata.listSchemas();
  }

  @PostMapping("/metadata-schemas")
  @ResponseStatus(HttpStatus.CREATED)
  public MetadataService.SchemaView create(@Valid @RequestBody SchemaRequest r) {
    return metadata.saveSchema(null, r.name(), r.description(), r.fields());
  }

  @PutMapping("/metadata-schemas/{id}")
  public MetadataService.SchemaView update(@PathVariable UUID id, @Valid @RequestBody SchemaRequest r) {
    return metadata.saveSchema(id, r.name(), r.description(), r.fields());
  }

  @DeleteMapping("/metadata-schemas/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(@PathVariable UUID id) {
    metadata.deleteSchema(id);
  }

  @GetMapping("/tags")
  public List<MetadataService.TagView> tags(@RequestParam(required = false) String prefix) {
    return metadata.listTags(prefix);
  }
}

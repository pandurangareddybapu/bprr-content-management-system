package com.bprr.ecm.search.api;

import com.bprr.ecm.search.application.SearchModels;
import com.bprr.ecm.search.application.SearchService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/search")
public class SearchController {
  private final SearchService search;

  public SearchController(SearchService search) {
    this.search = search;
  }

  /** Metadata-focused search (name, tags, description, custom metadata). */
  @PostMapping("/documents")
  public SearchModels.SearchResponse documents(@RequestBody SearchModels.SearchRequest r) {
    return search.search(withScope(r, "documents"));
  }

  /** Full-text search including extracted text and OCR. */
  @PostMapping("/content")
  public SearchModels.SearchResponse content(@RequestBody SearchModels.SearchRequest r) {
    return search.search(withScope(r, "content"));
  }

  /** Images, audio and video. */
  @PostMapping("/media")
  public SearchModels.SearchResponse media(@RequestBody SearchModels.SearchRequest r) {
    return search.search(withScope(r, "media"));
  }

  /** All filters, full text, facets. */
  @PostMapping("/advanced")
  public SearchModels.SearchResponse advanced(@RequestBody SearchModels.SearchRequest r) {
    return search.search(withScope(r, r.scope() == null ? "all" : r.scope()));
  }

  @GetMapping("/suggest")
  public List<String> suggest(@RequestParam String q) {
    return search.suggest(q);
  }

  private static SearchModels.SearchRequest withScope(SearchModels.SearchRequest r, String scope) {
    return new SearchModels.SearchRequest(r.query(), scope, r.categories(), r.mimeTypes(), r.statuses(), r.ownerId(),
        r.departmentId(), r.folderId(), r.tags(), r.createdFrom(), r.createdTo(), r.updatedFrom(), r.updatedTo(),
        r.sizeMin(), r.sizeMax(), r.metadata(), r.sort(), r.cursor(), r.limit());
  }
}

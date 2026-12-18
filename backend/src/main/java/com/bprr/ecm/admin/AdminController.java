package com.bprr.ecm.admin;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class AdminController {
  private final AdminService admin;

  public AdminController(AdminService admin) {
    this.admin = admin;
  }

  @GetMapping("/dashboard")
  public Map<String, Object> dashboard() {
    return admin.dashboard();
  }

  @GetMapping("/admin/stats")
  public Map<String, Object> stats() {
    return admin.stats();
  }

  @GetMapping("/admin/processing-jobs")
  public List<Map<String, Object>> jobs(@RequestParam(required = false) String status,
                                        @RequestParam(required = false) String jobType,
                                        @RequestParam(required = false) UUID documentId) {
    return admin.jobs(status, jobType, documentId);
  }

  @PostMapping("/admin/processing-jobs/{id}/retry")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public void retry(@PathVariable UUID id) {
    admin.retry(id);
  }

  @PostMapping("/admin/documents/{id}/reprocess")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public void reprocess(@PathVariable UUID id) {
    admin.reprocess(id);
  }

  @PostMapping("/admin/search/reindex")
  public Map<String, Integer> reindex() {
    return Map.of("reindexed", admin.reindexTenant());
  }

  @GetMapping("/documents/{id}/processing")
  public List<Map<String, Object>> documentJobs(@PathVariable UUID id) {
    return admin.jobs(null, null, id);
  }
}

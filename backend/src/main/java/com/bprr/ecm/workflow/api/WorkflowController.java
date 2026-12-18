package com.bprr.ecm.workflow.api;

import com.bprr.ecm.workflow.application.WorkflowService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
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
public class WorkflowController {

  public record DefinitionRequest(@NotBlank String name, String description, @NotNull List<WorkflowService.Step> steps,
                                  Boolean active) {}
  public record SubmitRequest(@NotNull UUID documentId, String comment) {}
  public record DecisionRequest(String comment) {}

  private final WorkflowService workflows;

  public WorkflowController(WorkflowService workflows) {
    this.workflows = workflows;
  }

  @GetMapping("/workflows")
  public List<WorkflowService.DefinitionView> definitions() {
    return workflows.definitions();
  }

  @PostMapping("/workflows")
  @ResponseStatus(HttpStatus.CREATED)
  public WorkflowService.DefinitionView create(@Valid @RequestBody DefinitionRequest r) {
    return workflows.saveDefinition(null, r.name(), r.description(), r.steps(), r.active() == null || r.active());
  }

  @PutMapping("/workflows/{id}")
  public WorkflowService.DefinitionView update(@PathVariable UUID id, @Valid @RequestBody DefinitionRequest r) {
    return workflows.saveDefinition(id, r.name(), r.description(), r.steps(), r.active() == null || r.active());
  }

  /** Submits a document to the workflow definition {@code id}. */
  @PostMapping("/workflows/{id}/submit")
  @ResponseStatus(HttpStatus.CREATED)
  public WorkflowService.InstanceView submit(@PathVariable UUID id, @Valid @RequestBody SubmitRequest r) {
    return workflows.submit(id, r.documentId(), r.comment());
  }

  /** Approves the caller's pending task in workflow instance {@code id}. */
  @PostMapping("/workflows/{id}/approve")
  public WorkflowService.InstanceView approveInstance(@PathVariable UUID id, @RequestBody(required = false) DecisionRequest r) {
    return workflows.decideCurrent(id, true, r == null ? null : r.comment());
  }

  @PostMapping("/workflows/{id}/reject")
  public WorkflowService.InstanceView rejectInstance(@PathVariable UUID id, @RequestBody DecisionRequest r) {
    return workflows.decideCurrent(id, false, r.comment());
  }

  @PostMapping("/workflow-instances/{id}/cancel")
  public WorkflowService.InstanceView cancel(@PathVariable UUID id) {
    return workflows.cancel(id);
  }

  @GetMapping("/workflow-instances/{id}")
  public WorkflowService.InstanceView instance(@PathVariable UUID id) {
    return workflows.instance(id);
  }

  @GetMapping("/documents/{id}/workflows")
  public List<WorkflowService.InstanceView> forDocument(@PathVariable UUID id) {
    return workflows.forDocument(id);
  }

  @GetMapping("/workflow-tasks/inbox")
  public List<WorkflowService.TaskView> inbox(@RequestParam(defaultValue = "false") boolean includeClosed) {
    return workflows.inbox(includeClosed);
  }

  @PostMapping("/workflow-tasks/{id}/approve")
  public WorkflowService.InstanceView approve(@PathVariable UUID id, @RequestBody(required = false) DecisionRequest r) {
    return workflows.decide(id, true, r == null ? null : r.comment());
  }

  @PostMapping("/workflow-tasks/{id}/reject")
  public WorkflowService.InstanceView reject(@PathVariable UUID id, @RequestBody DecisionRequest r) {
    return workflows.decide(id, false, r.comment());
  }
}

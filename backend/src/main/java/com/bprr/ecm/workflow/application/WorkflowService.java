package com.bprr.ecm.workflow.application;

import com.bprr.ecm.access.application.AccessService;
import com.bprr.ecm.access.domain.Permission;
import com.bprr.ecm.audit.application.AuditService;
import com.bprr.ecm.common.api.ApiException;
import com.bprr.ecm.common.security.CurrentUser;
import com.bprr.ecm.common.security.Security;
import com.bprr.ecm.common.util.Ids;
import com.bprr.ecm.common.util.Json;
import com.bprr.ecm.content.application.DocumentService;
import com.bprr.ecm.content.domain.Document;
import com.bprr.ecm.content.domain.DocumentStatus;
import com.bprr.ecm.events.OutboxService;
import com.bprr.ecm.events.Topics;
import com.bprr.ecm.notification.application.NotificationService;
import com.fasterxml.jackson.core.type.TypeReference;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Sequential multi-step review/approval workflows on documents. */
@Service
public class WorkflowService {

  public record Step(String name, String assigneeType, UUID assigneeId, Integer dueDays) {}
  public record DefinitionView(UUID id, String name, String description, List<Step> steps, boolean active,
                               Instant createdAt) {}
  public record TaskView(UUID id, UUID instanceId, int stepIndex, String stepName, String assigneeType, UUID assigneeId,
                         String assigneeName, String status, Instant dueAt, UUID decidedBy, String decidedByName,
                         Instant decidedAt, String comment, Instant createdAt, UUID documentId, String documentName,
                         String workflowName, String startedByName) {}
  public record InstanceView(UUID id, UUID definitionId, String definitionName, UUID documentId, String documentName,
                             String status, int currentStep, UUID startedBy, String startedByName, Instant startedAt,
                             Instant completedAt, List<TaskView> tasks) {}

  private static final Set<String> ASSIGNEE_TYPES = Set.of("USER", "ROLE", "DEPARTMENT");

  private final JdbcTemplate jdbc;
  private final DocumentService documents;
  private final AccessService access;
  private final AuditService audit;
  private final NotificationService notifications;
  private final OutboxService outbox;

  public WorkflowService(JdbcTemplate jdbc, DocumentService documents, AccessService access, AuditService audit,
                         NotificationService notifications, OutboxService outbox) {
    this.jdbc = jdbc;
    this.documents = documents;
    this.access = access;
    this.audit = audit;
    this.notifications = notifications;
    this.outbox = outbox;
  }

  // ------------------------------------------------------------------ definitions

  @Transactional(readOnly = true)
  public List<DefinitionView> definitions() {
    return jdbc.query("SELECT id, name, description, steps::text, active, created_at FROM workflow_definitions "
            + "WHERE tenant_id = ? ORDER BY name",
        (rs, i) -> new DefinitionView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
            Json.read(rs.getString(4), new TypeReference<List<Step>>() {}), rs.getBoolean(5),
            rs.getTimestamp(6).toInstant()), Security.current().requireTenant());
  }

  @Transactional
  public DefinitionView saveDefinition(UUID id, String name, String description, List<Step> steps, boolean active) {
    CurrentUser u = Security.current();
    u.requirePermission("WORKFLOW_MANAGE");
    UUID tenantId = u.requireTenant();
    if (steps == null || steps.isEmpty() || steps.size() > 20) {
      throw ApiException.badRequest("INVALID_STEPS", "A workflow needs 1-20 steps");
    }
    for (Step s : steps) {
      if (s.name() == null || s.name().isBlank() || !ASSIGNEE_TYPES.contains(s.assigneeType()) || s.assigneeId() == null) {
        throw ApiException.badRequest("INVALID_STEPS", "Each step needs a name and a USER/ROLE/DEPARTMENT assignee");
      }
      String table = switch (s.assigneeType()) {
        case "USER" -> "SELECT count(*) FROM tenant_memberships WHERE tenant_id = ? AND user_id = ?";
        case "ROLE" -> "SELECT count(*) FROM roles WHERE tenant_id = ? AND id = ?";
        default -> "SELECT count(*) FROM departments WHERE tenant_id = ? AND id = ?";
      };
      Integer n = jdbc.queryForObject(table, Integer.class, tenantId, s.assigneeId());
      if (n == null || n == 0) {
        throw ApiException.badRequest("INVALID_STEPS", "Unknown assignee for step '" + s.name() + "'");
      }
    }
    UUID did = id == null ? Ids.newId() : id;
    if (id == null) {
      jdbc.update("INSERT INTO workflow_definitions (id, tenant_id, name, description, steps, active, created_by) "
          + "VALUES (?, ?, ?, ?, ?::jsonb, ?, ?)", did, tenantId, name, description, Json.write(steps), active, u.userId());
    } else if (jdbc.update("UPDATE workflow_definitions SET name = ?, description = ?, steps = ?::jsonb, active = ? "
        + "WHERE id = ? AND tenant_id = ?", name, description, Json.write(steps), active, id, tenantId) == 0) {
      throw ApiException.notFound("Workflow");
    }
    audit.record(id == null ? "WORKFLOW_DEFINITION_CREATED" : "WORKFLOW_DEFINITION_UPDATED", "WORKFLOW", did, null,
        Map.of("name", name));
    return definitions().stream().filter(d -> d.id().equals(did)).findFirst().orElseThrow();
  }

  // ------------------------------------------------------------------ instances

  @Transactional
  public InstanceView submit(UUID definitionId, UUID documentId, String comment) {
    CurrentUser u = Security.current();
    UUID tenantId = u.requireTenant();
    DefinitionView def = definitions().stream().filter(d -> d.id().equals(definitionId) && d.active()).findFirst()
        .orElseThrow(() -> ApiException.notFound("Workflow"));
    Document d = documents.load(documentId, false);
    access.requireDocument(u, d, Permission.WRITE, "WORKFLOW_SUBMIT");
    documents.guardEditable(d, u, false);
    if (d.getCurrentVersionId() == null) {
      throw ApiException.conflict("NOT_READY", "The document is still being processed");
    }
    if (!List.of(DocumentStatus.ACTIVE, DocumentStatus.APPROVED, DocumentStatus.REJECTED).contains(d.getStatus())) {
      throw ApiException.conflict("INVALID_STATE", "Document in status " + d.getStatus() + " cannot be submitted");
    }
    UUID instanceId = Ids.newId();
    try {
      jdbc.update("INSERT INTO workflow_instances (id, tenant_id, definition_id, document_id, version_id, status, current_step, "
              + "started_by) VALUES (?, ?, ?, ?, ?, 'IN_PROGRESS', 0, ?)",
          instanceId, tenantId, definitionId, documentId, d.getCurrentVersionId(), u.userId());
    } catch (org.springframework.dao.DuplicateKeyException e) {
      throw ApiException.conflict("WORKFLOW_ACTIVE", "The document already has an active workflow");
    }
    d.setStatus(DocumentStatus.IN_REVIEW);
    createTask(tenantId, instanceId, 0, def.steps().get(0), d, def.name(), u.displayName());
    audit.record("WORKFLOW_SUBMITTED", "DOCUMENT", documentId, documentId,
        Map.of("workflow", def.name(), "instanceId", instanceId.toString(), "comment", comment == null ? "" : comment));
    outbox.publish(Topics.DOCUMENT_UPDATED, tenantId, documentId, null, Map.of("reason", "workflow"));
    return instance(instanceId);
  }

  @Transactional
  public InstanceView decide(UUID taskId, boolean approve, String comment) {
    CurrentUser u = Security.current();
    UUID tenantId = u.requireTenant();
    TaskView task = taskById(taskId);
    if (!"PENDING".equals(task.status())) {
      throw ApiException.conflict("TASK_CLOSED", "Task is already " + task.status());
    }
    if (!isAssignee(u, task) && !u.isTenantAdmin()) {
      throw ApiException.forbidden("You are not an assignee of this task");
    }
    if (!approve && (comment == null || comment.isBlank())) {
      throw ApiException.badRequest("COMMENT_REQUIRED", "A comment is required when rejecting");
    }
    jdbc.update("UPDATE workflow_tasks SET status = ?, decided_by = ?, decided_at = NOW(), comment = ? WHERE id = ? AND status = 'PENDING'",
        approve ? "APPROVED" : "REJECTED", u.userId(), comment, taskId);
    Map<String, Object> inst = jdbc.queryForMap("SELECT definition_id, document_id, started_by, current_step FROM workflow_instances "
        + "WHERE id = ? AND tenant_id = ? FOR UPDATE", task.instanceId(), tenantId);
    UUID documentId = (UUID) inst.get("document_id");
    UUID startedBy = (UUID) inst.get("started_by");
    DefinitionView def = definitions().stream().filter(x -> x.id().equals(inst.get("definition_id"))).findFirst().orElseThrow();
    Document d = documents.load(documentId, true);
    String outcome;
    if (!approve) {
      jdbc.update("UPDATE workflow_instances SET status = 'REJECTED', completed_at = NOW() WHERE id = ?", task.instanceId());
      jdbc.update("UPDATE workflow_tasks SET status = 'CANCELLED' WHERE instance_id = ? AND status = 'PENDING'", task.instanceId());
      d.setStatus(DocumentStatus.REJECTED);
      outcome = "REJECTED";
    } else if (task.stepIndex() + 1 < def.steps().size()) {
      int next = task.stepIndex() + 1;
      jdbc.update("UPDATE workflow_instances SET current_step = ? WHERE id = ?", next, task.instanceId());
      createTask(tenantId, task.instanceId(), next, def.steps().get(next), d, def.name(), name(startedBy));
      outcome = "ADVANCED";
    } else {
      jdbc.update("UPDATE workflow_instances SET status = 'APPROVED', completed_at = NOW() WHERE id = ?", task.instanceId());
      d.setStatus(DocumentStatus.APPROVED);
      outcome = "APPROVED";
    }
    audit.record(approve ? "WORKFLOW_TASK_APPROVED" : "WORKFLOW_TASK_REJECTED", "DOCUMENT", documentId, documentId,
        Map.of("step", task.stepName(), "comment", comment == null ? "" : comment, "outcome", outcome));
    if (!"ADVANCED".equals(outcome)) {
      notifications.notify(tenantId, startedBy, "WORKFLOW_" + outcome, d.getName() + " was " + outcome.toLowerCase(),
          "Workflow '" + def.name() + "' " + outcome.toLowerCase() + " by " + u.displayName()
              + (comment == null || comment.isBlank() ? "" : ": " + comment), "/documents/" + documentId);
      outbox.publish(Topics.WORKFLOW_COMPLETED, tenantId, documentId, null,
          Map.of("instanceId", task.instanceId().toString(), "outcome", outcome));
    }
    outbox.publish(Topics.DOCUMENT_UPDATED, tenantId, documentId, null, Map.of("reason", "workflow"));
    return instance(task.instanceId());
  }

  /** Approves/rejects the caller's current pending task of an instance (API convenience). */
  @Transactional
  public InstanceView decideCurrent(UUID instanceId, boolean approve, String comment) {
    CurrentUser u = Security.current();
    InstanceView inst = instance(instanceId);
    TaskView task = inst.tasks().stream().filter(t -> "PENDING".equals(t.status()) && (isAssignee(u, t) || u.isTenantAdmin()))
        .findFirst().orElseThrow(() -> ApiException.forbidden("No pending task assigned to you in this workflow"));
    return decide(task.id(), approve, comment);
  }

  @Transactional
  public InstanceView cancel(UUID instanceId) {
    CurrentUser u = Security.current();
    InstanceView inst = instance(instanceId);
    if (!"IN_PROGRESS".equals(inst.status())) {
      throw ApiException.conflict("NOT_ACTIVE", "Workflow is not in progress");
    }
    if (!inst.startedBy().equals(u.userId()) && !u.hasPermission("WORKFLOW_MANAGE")) {
      throw ApiException.forbidden("Only the submitter or a workflow manager can cancel");
    }
    jdbc.update("UPDATE workflow_instances SET status = 'CANCELLED', completed_at = NOW() WHERE id = ?", instanceId);
    jdbc.update("UPDATE workflow_tasks SET status = 'CANCELLED' WHERE instance_id = ? AND status = 'PENDING'", instanceId);
    Document d = documents.load(inst.documentId(), true);
    d.setStatus(DocumentStatus.ACTIVE);
    audit.record("WORKFLOW_CANCELLED", "DOCUMENT", inst.documentId(), inst.documentId(), Map.of("instanceId", instanceId.toString()));
    return instance(instanceId);
  }

  @Transactional(readOnly = true)
  public List<TaskView> inbox(boolean includeClosed) {
    CurrentUser u = Security.current();
    AccessService.Principals p = access.principals(u);
    return jdbc.query(TASK_SELECT + " WHERE t.tenant_id = ? AND (" + (includeClosed ? "t.decided_by = ? OR " : "")
            + "(t.status = 'PENDING' AND ((t.assignee_type = 'USER' AND t.assignee_id = ?) "
            + "OR (t.assignee_type = 'ROLE' AND t.assignee_id = ANY(?)) OR (t.assignee_type = 'DEPARTMENT' AND t.assignee_id = ANY(?))))) "
            + "ORDER BY t.created_at DESC LIMIT 200",
        this::mapTask, includeClosed
            ? new Object[] {u.requireTenant(), u.userId(), u.userId(), array(p.roleIds()), array(p.departmentIds())}
            : new Object[] {u.requireTenant(), u.userId(), array(p.roleIds()), array(p.departmentIds())});
  }

  @Transactional(readOnly = true)
  public List<InstanceView> forDocument(UUID documentId) {
    Document d = documents.load(documentId, false);
    access.requireDocument(Security.current(), d, Permission.READ, "WORKFLOW_READ");
    List<UUID> ids = jdbc.queryForList("SELECT id FROM workflow_instances WHERE tenant_id = ? AND document_id = ? "
        + "ORDER BY started_at DESC", UUID.class, d.getTenantId(), documentId);
    return ids.stream().map(this::instance).toList();
  }

  @Transactional(readOnly = true)
  public InstanceView instance(UUID instanceId) {
    UUID tenantId = Security.current().requireTenant();
    List<TaskView> tasks = jdbc.query(TASK_SELECT + " WHERE t.tenant_id = ? AND t.instance_id = ? ORDER BY t.step_index, t.created_at",
        this::mapTask, tenantId, instanceId);
    return jdbc.query("SELECT i.*, wd.name AS dname, d.name AS docname, u.display_name AS sname FROM workflow_instances i "
            + "JOIN workflow_definitions wd ON wd.id = i.definition_id JOIN documents d ON d.id = i.document_id "
            + "JOIN users u ON u.id = i.started_by WHERE i.id = ? AND i.tenant_id = ?",
        rs -> {
          if (!rs.next()) {
            throw ApiException.notFound("Workflow instance");
          }
          Timestamp done = rs.getTimestamp("completed_at");
          return new InstanceView(rs.getObject("id", UUID.class), rs.getObject("definition_id", UUID.class),
              rs.getString("dname"), rs.getObject("document_id", UUID.class), rs.getString("docname"),
              rs.getString("status"), rs.getInt("current_step"), rs.getObject("started_by", UUID.class),
              rs.getString("sname"), rs.getTimestamp("started_at").toInstant(), done == null ? null : done.toInstant(), tasks);
        }, instanceId, tenantId);
  }

  private void createTask(UUID tenantId, UUID instanceId, int index, Step step, Document d, String workflowName,
                          String submitter) {
    UUID taskId = Ids.newId();
    Instant due = step.dueDays() == null ? null : Instant.now().plusSeconds(step.dueDays() * 86400L);
    jdbc.update("INSERT INTO workflow_tasks (id, tenant_id, instance_id, step_index, step_name, assignee_type, assignee_id, "
            + "status, due_at) VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING', ?)",
        taskId, tenantId, instanceId, index, step.name(), step.assigneeType(), step.assigneeId(),
        due == null ? null : Timestamp.from(due));
    notifications.notifyPrincipal(tenantId, step.assigneeType(), step.assigneeId(), "WORKFLOW_TASK",
        "Approval requested: " + d.getName(), workflowName + " – step '" + step.name() + "' submitted by " + submitter,
        "/approvals");
    outbox.publish(Topics.WORKFLOW_TASK_ASSIGNED, tenantId, d.getId(), null,
        Map.of("taskId", taskId.toString(), "assigneeType", step.assigneeType(), "assigneeId", step.assigneeId().toString()));
  }

  private boolean isAssignee(CurrentUser u, TaskView t) {
    return switch (t.assigneeType()) {
      case "USER" -> t.assigneeId().equals(u.userId());
      case "ROLE" -> u.roleIds().contains(t.assigneeId());
      case "DEPARTMENT" -> List.of(access.principals(u).departmentIds()).contains(t.assigneeId());
      default -> false;
    };
  }

  private TaskView taskById(UUID taskId) {
    List<TaskView> t = jdbc.query(TASK_SELECT + " WHERE t.tenant_id = ? AND t.id = ?", this::mapTask,
        Security.current().requireTenant(), taskId);
    if (t.isEmpty()) {
      throw ApiException.notFound("Task");
    }
    return t.get(0);
  }

  private static final String TASK_SELECT = "SELECT t.*, i.document_id, d.name AS docname, wd.name AS wfname, "
      + "su.display_name AS starter, du.display_name AS decider, "
      + "CASE t.assignee_type WHEN 'USER' THEN (SELECT display_name FROM users WHERE id = t.assignee_id) "
      + "WHEN 'ROLE' THEN (SELECT name FROM roles WHERE id = t.assignee_id) "
      + "ELSE (SELECT name FROM departments WHERE id = t.assignee_id) END AS assignee_name "
      + "FROM workflow_tasks t JOIN workflow_instances i ON i.id = t.instance_id "
      + "JOIN documents d ON d.id = i.document_id JOIN workflow_definitions wd ON wd.id = i.definition_id "
      + "JOIN users su ON su.id = i.started_by LEFT JOIN users du ON du.id = t.decided_by";

  private TaskView mapTask(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
    Timestamp due = rs.getTimestamp("due_at");
    Timestamp decided = rs.getTimestamp("decided_at");
    return new TaskView(rs.getObject("id", UUID.class), rs.getObject("instance_id", UUID.class), rs.getInt("step_index"),
        rs.getString("step_name"), rs.getString("assignee_type"), rs.getObject("assignee_id", UUID.class),
        rs.getString("assignee_name"), rs.getString("status"), due == null ? null : due.toInstant(),
        rs.getObject("decided_by", UUID.class), rs.getString("decider"), decided == null ? null : decided.toInstant(),
        rs.getString("comment"), rs.getTimestamp("created_at").toInstant(), rs.getObject("document_id", UUID.class),
        rs.getString("docname"), rs.getString("wfname"), rs.getString("starter"));
  }

  private java.sql.Array array(UUID[] ids) {
    return jdbc.execute((java.sql.Connection c) -> c.createArrayOf("uuid", ids));
  }

  private String name(UUID userId) {
    return jdbc.query("SELECT display_name FROM users WHERE id = ?", rs -> rs.next() ? rs.getString(1) : "", userId);
  }

  static List<Step> copy(List<Step> steps) {
    return new ArrayList<>(steps);
  }
}

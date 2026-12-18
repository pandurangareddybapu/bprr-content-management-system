package com.bprr.ecm.processing.application;

import com.bprr.ecm.common.util.Ids;
import com.bprr.ecm.common.util.Json;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistent state of processing jobs (attempts, status, errors) in PostgreSQL. */
@Repository
public class JobStore {

  public record Job(UUID id, UUID tenantId, UUID documentId, UUID versionId, String jobType, String status,
                    int attempts, int maxAttempts, String lastError, String result, Instant createdAt,
                    Instant startedAt, Instant finishedAt, Instant updatedAt) {
    public boolean isTerminal() {
      return "SUCCEEDED".equals(status) || "SKIPPED".equals(status) || "DEAD".equals(status);
    }
  }

  private final JdbcTemplate jdbc;

  public JobStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** Creates the job if absent (unique per version and type) and returns it. */
  public Job ensure(UUID tenantId, UUID documentId, UUID versionId, String jobType, int maxAttempts) {
    jdbc.update("INSERT INTO processing_jobs (id, tenant_id, document_id, version_id, job_type, status, max_attempts) "
            + "VALUES (?, ?, ?, ?, ?, 'PENDING', ?) ON CONFLICT (version_id, job_type) DO NOTHING",
        Ids.newId(), tenantId, documentId, versionId, jobType, maxAttempts);
    return find(versionId, jobType);
  }

  public Job find(UUID versionId, String jobType) {
    List<Job> jobs = jdbc.query("SELECT * FROM processing_jobs WHERE version_id = ? AND job_type = ?", this::map,
        versionId, jobType);
    return jobs.isEmpty() ? null : jobs.get(0);
  }

  public Job get(UUID id) {
    List<Job> jobs = jdbc.query("SELECT * FROM processing_jobs WHERE id = ?", this::map, id);
    return jobs.isEmpty() ? null : jobs.get(0);
  }

  public List<Job> forVersion(UUID versionId) {
    return jdbc.query("SELECT * FROM processing_jobs WHERE version_id = ? ORDER BY created_at", this::map, versionId);
  }

  public List<Job> forDocument(UUID tenantId, UUID documentId) {
    return jdbc.query("SELECT * FROM processing_jobs WHERE tenant_id = ? AND document_id = ? ORDER BY created_at DESC",
        this::map, tenantId, documentId);
  }

  /** Claims the job for execution; returns false if it is already running or terminal. */
  public boolean markRunning(UUID id) {
    return jdbc.update("UPDATE processing_jobs SET status = 'RUNNING', attempts = attempts + 1, started_at = NOW(), "
        + "updated_at = NOW() WHERE id = ? AND status IN ('PENDING','FAILED')", id) == 1;
  }

  public void finish(UUID id, String status, Map<String, Object> result) {
    jdbc.update("UPDATE processing_jobs SET status = ?, result = ?::jsonb, finished_at = NOW(), updated_at = NOW(), "
        + "last_error = NULL WHERE id = ?", status, result == null ? null : Json.write(result), id);
  }

  public void fail(UUID id, String error, boolean dead) {
    jdbc.update("UPDATE processing_jobs SET status = ?, last_error = ?, updated_at = NOW(), "
            + "finished_at = CASE WHEN ? THEN NOW() ELSE finished_at END WHERE id = ?",
        dead ? "DEAD" : "FAILED", error.length() > 4000 ? error.substring(0, 4000) : error, dead, id);
  }

  public void resetForRetry(UUID id) {
    jdbc.update("UPDATE processing_jobs SET status = 'PENDING', attempts = 0, last_error = NULL, finished_at = NULL, "
        + "updated_at = NOW() WHERE id = ?", id);
  }

  private Job map(ResultSet rs, int i) throws SQLException {
    return new Job(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
        rs.getObject("document_id", UUID.class), rs.getObject("version_id", UUID.class), rs.getString("job_type"),
        rs.getString("status"), rs.getInt("attempts"), rs.getInt("max_attempts"), rs.getString("last_error"),
        rs.getString("result"), ts(rs, "created_at"), ts(rs, "started_at"), ts(rs, "finished_at"), ts(rs, "updated_at"));
  }

  private static Instant ts(ResultSet rs, String col) throws SQLException {
    java.sql.Timestamp t = rs.getTimestamp(col);
    return t == null ? null : t.toInstant();
  }
}

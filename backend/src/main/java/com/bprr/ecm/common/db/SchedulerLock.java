package com.bprr.ecm.common.db;

import com.bprr.ecm.common.tenant.TenantContext;
import java.lang.management.ManagementFactory;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Lease-based lock so that scheduled jobs run on one instance at a time across the cluster. */
@Component
public class SchedulerLock {
  private static final Logger log = LoggerFactory.getLogger(SchedulerLock.class);
  private static final String NODE = ManagementFactory.getRuntimeMXBean().getName();

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;

  public SchedulerLock(JdbcTemplate jdbc, TransactionTemplate tx) {
    this.jdbc = jdbc;
    this.tx = tx;
  }

  /** Runs {@code work} if the lease could be acquired; returns whether it ran. */
  public boolean runExclusive(String name, Duration lease, Runnable work) {
    Boolean acquired = TenantContext.callAsSystem(() -> tx.execute(s -> jdbc.update(
        "INSERT INTO scheduler_locks (name, locked_until, locked_by) VALUES (?, NOW() + make_interval(secs => ?), ?) "
            + "ON CONFLICT (name) DO UPDATE SET locked_until = EXCLUDED.locked_until, locked_by = EXCLUDED.locked_by "
            + "WHERE scheduler_locks.locked_until < NOW()", name, (double) lease.toSeconds(), NODE) == 1));
    if (!Boolean.TRUE.equals(acquired)) {
      return false;
    }
    try {
      work.run();
      return true;
    } catch (RuntimeException e) {
      log.error("Scheduled job {} failed", name, e);
      return true;
    } finally {
      TenantContext.runAsSystem(() -> tx.executeWithoutResult(s ->
          jdbc.update("UPDATE scheduler_locks SET locked_until = NOW() WHERE name = ? AND locked_by = ?", name, NODE)));
    }
  }
}

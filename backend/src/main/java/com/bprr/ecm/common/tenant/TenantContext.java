package com.bprr.ecm.common.tenant;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Thread-bound tenant context. It is applied to every database transaction
 * (see {@link com.bprr.ecm.common.db.TenantAwareTransactionManager}) so that
 * PostgreSQL row-level security policies isolate tenants as defense in depth.
 */
public final class TenantContext {

  private record State(UUID tenantId, boolean system) {}

  private static final ThreadLocal<State> CURRENT = new ThreadLocal<>();

  private TenantContext() {}

  public static UUID tenantId() {
    State s = CURRENT.get();
    return s == null ? null : s.tenantId();
  }

  public static UUID requireTenantId() {
    UUID id = tenantId();
    if (id == null) {
      throw new IllegalStateException("No tenant context bound to the current thread");
    }
    return id;
  }

  public static boolean isSystem() {
    State s = CURRENT.get();
    return s != null && s.system();
  }

  public static void set(UUID tenantId) {
    CURRENT.set(new State(tenantId, false));
  }

  public static void clear() {
    CURRENT.remove();
  }

  /** Runs work scoped to one tenant, restoring the previous context afterwards. */
  public static <T> T callAs(UUID tenantId, Supplier<T> work) {
    State previous = CURRENT.get();
    CURRENT.set(new State(tenantId, false));
    try {
      return work.get();
    } finally {
      restore(previous);
    }
  }

  public static void runAs(UUID tenantId, Runnable work) {
    callAs(tenantId, () -> { work.run(); return null; });
  }

  /**
   * Runs platform-level work (outbox relay, scheduled maintenance, public share
   * resolution) that legitimately spans tenants. Use sparingly and never with
   * user-controlled tenant selection.
   */
  public static <T> T callAsSystem(Supplier<T> work) {
    State previous = CURRENT.get();
    CURRENT.set(new State(previous == null ? null : previous.tenantId(), true));
    try {
      return work.get();
    } finally {
      restore(previous);
    }
  }

  public static void runAsSystem(Runnable work) {
    callAsSystem(() -> { work.run(); return null; });
  }

  private static void restore(State previous) {
    if (previous == null) {
      CURRENT.remove();
    } else {
      CURRENT.set(previous);
    }
  }
}

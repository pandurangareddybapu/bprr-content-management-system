package com.bprr.ecm.access.application;

import java.util.Map;

/** Optional external policy evaluation (Open Policy Agent) for attribute-rich rules. */
public interface PolicyDecisionPort {
  /** Returns true to allow; called only after built-in RBAC/ACL checks have passed. */
  boolean allow(String action, Map<String, Object> input);
}

package com.bprr.ecm.common.security;

import com.bprr.ecm.common.api.ApiException;

/** Static accessor for the request-scoped {@link CurrentUser}. */
public final class Security {
  private static final ThreadLocal<CurrentUser> CURRENT = new ThreadLocal<>();

  private Security() {}

  public static CurrentUser current() {
    CurrentUser user = CURRENT.get();
    if (user == null) {
      throw ApiException.unauthorized("Authentication required");
    }
    return user;
  }

  public static CurrentUser currentOrNull() {
    return CURRENT.get();
  }

  public static void set(CurrentUser user) {
    CURRENT.set(user);
  }

  public static void clear() {
    CURRENT.remove();
  }
}

package com.bprr.ecm.access.domain;

/** Hierarchical resource permission: MANAGE implies WRITE implies READ. */
public enum Permission {
  NONE(0), READ(1), WRITE(2), MANAGE(3);

  private final int level;

  Permission(int level) {
    this.level = level;
  }

  public int level() {
    return level;
  }

  public boolean includes(Permission other) {
    return level >= other.level;
  }

  public static Permission ofLevel(int level) {
    for (Permission p : values()) {
      if (p.level == level) {
        return p;
      }
    }
    return level > 3 ? MANAGE : NONE;
  }
}

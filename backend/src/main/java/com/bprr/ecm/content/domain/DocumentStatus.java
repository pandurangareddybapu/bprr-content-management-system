package com.bprr.ecm.content.domain;

/** Document lifecycle states. */
public enum DocumentStatus {
  UPLOADING, PROCESSING, ACTIVE, IN_REVIEW, APPROVED, REJECTED, ARCHIVED, QUARANTINED, DELETED;

  public boolean isReadable() {
    return this != UPLOADING && this != QUARANTINED;
  }

  public boolean allowsContentChange() {
    return this == ACTIVE || this == APPROVED || this == REJECTED || this == PROCESSING;
  }
}

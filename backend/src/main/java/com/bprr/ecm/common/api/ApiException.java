package com.bprr.ecm.common.api;

import java.util.Map;
import org.springframework.http.HttpStatus;

/** Business/API exception carrying an HTTP status and a stable machine-readable code. */
public class ApiException extends RuntimeException {
  private final HttpStatus status;
  private final String code;
  private final Map<String, Object> details;

  public ApiException(HttpStatus status, String code, String message) {
    this(status, code, message, Map.of());
  }

  public ApiException(HttpStatus status, String code, String message, Map<String, Object> details) {
    super(message);
    this.status = status;
    this.code = code;
    this.details = details;
  }

  public HttpStatus status() { return status; }
  public String code() { return code; }
  public Map<String, Object> details() { return details; }

  public static ApiException notFound(String what) {
    return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", what + " not found");
  }
  public static ApiException forbidden(String message) {
    return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", message);
  }
  public static ApiException badRequest(String code, String message) {
    return new ApiException(HttpStatus.BAD_REQUEST, code, message);
  }
  public static ApiException conflict(String code, String message) {
    return new ApiException(HttpStatus.CONFLICT, code, message);
  }
  public static ApiException preconditionFailed(String message) {
    return new ApiException(HttpStatus.PRECONDITION_FAILED, "PRECONDITION_FAILED", message);
  }
  public static ApiException locked(String code, String message) {
    return new ApiException(HttpStatus.LOCKED, code, message);
  }
  public static ApiException unauthorized(String message) {
    return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", message);
  }
}

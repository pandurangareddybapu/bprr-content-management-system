package com.bprr.ecm.common.api;

import com.bprr.ecm.common.web.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {
  private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  @ExceptionHandler(ApiException.class)
  ResponseEntity<ApiError> api(ApiException e, HttpServletRequest req) {
    return build(e.status(), e.code(), e.getMessage(), req, e.details());
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ResponseEntity<ApiError> validation(MethodArgumentNotValidException e, HttpServletRequest req) {
    Map<String, Object> fields = new LinkedHashMap<>();
    e.getBindingResult().getFieldErrors().forEach(f -> fields.put(f.getField(), f.getDefaultMessage()));
    return build(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request validation failed", req, Map.of("fields", fields));
  }

  @ExceptionHandler(ConstraintViolationException.class)
  ResponseEntity<ApiError> constraint(ConstraintViolationException e, HttpServletRequest req) {
    return build(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", e.getMessage(), req, Map.of());
  }

  @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
      MissingServletRequestParameterException.class, MissingRequestHeaderException.class})
  ResponseEntity<ApiError> badRequest(Exception e, HttpServletRequest req) {
    return build(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "Malformed request: " + rootMessage(e), req, Map.of());
  }

  @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
  ResponseEntity<ApiError> optimistic(Exception e, HttpServletRequest req) {
    return build(HttpStatus.CONFLICT, "CONCURRENT_MODIFICATION",
        "The resource was modified concurrently; reload and retry", req, Map.of());
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  ResponseEntity<ApiError> integrity(DataIntegrityViolationException e, HttpServletRequest req) {
    String msg = rootMessage(e);
    if (msg != null && msg.contains("duplicate key")) {
      return build(HttpStatus.CONFLICT, "DUPLICATE", "A resource with the same unique value already exists", req, Map.of());
    }
    log.warn("Data integrity violation: {}", msg);
    return build(HttpStatus.CONFLICT, "INTEGRITY_VIOLATION", "The request violates a data constraint", req, Map.of());
  }

  @ExceptionHandler(AccessDeniedException.class)
  ResponseEntity<ApiError> denied(AccessDeniedException e, HttpServletRequest req) {
    return build(HttpStatus.FORBIDDEN, "FORBIDDEN", "Access denied", req, Map.of());
  }

  @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
  ResponseEntity<ApiError> method(HttpRequestMethodNotSupportedException e, HttpServletRequest req) {
    return build(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", e.getMessage(), req, Map.of());
  }

  @ExceptionHandler(NoResourceFoundException.class)
  ResponseEntity<ApiError> noResource(NoResourceFoundException e, HttpServletRequest req) {
    return build(HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found", req, Map.of());
  }

  @ExceptionHandler(MaxUploadSizeExceededException.class)
  ResponseEntity<ApiError> tooLarge(Exception e, HttpServletRequest req) {
    return build(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "Request payload too large", req, Map.of());
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<ApiError> unexpected(Exception e, HttpServletRequest req) {
    log.error("Unhandled error on {} {}", req.getMethod(), req.getRequestURI(), e);
    return build(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "An unexpected error occurred", req, Map.of());
  }

  private ResponseEntity<ApiError> build(HttpStatus status, String code, String message,
                                         HttpServletRequest req, Map<String, Object> details) {
    ApiError body = new ApiError(status.value(), code, message, MDC.get(CorrelationIdFilter.MDC_KEY),
        req.getRequestURI(), Instant.now(), details);
    return ResponseEntity.status(status).body(body);
  }

  private static String rootMessage(Throwable e) {
    Throwable t = e;
    while (t.getCause() != null && t.getCause() != t) {
      t = t.getCause();
    }
    return t.getMessage();
  }
}

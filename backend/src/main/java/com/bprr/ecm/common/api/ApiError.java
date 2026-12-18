package com.bprr.ecm.common.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.Map;

/** Consistent error object returned by every API. */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ApiError(
    int status,
    String code,
    String message,
    String correlationId,
    String path,
    Instant timestamp,
    Map<String, Object> details) {}

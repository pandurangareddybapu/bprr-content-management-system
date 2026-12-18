package com.bprr.ecm.common.api;

import java.util.List;

/** Cursor-paginated response with stable sorting. */
public record PageResponse<T>(List<T> items, String nextCursor, Long total) {
  public static <T> PageResponse<T> of(List<T> items, String nextCursor) {
    return new PageResponse<>(items, nextCursor, null);
  }
}

package com.bprr.ecm.common.util;

import com.bprr.ecm.common.api.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/**
 * Opaque cursor for keyset ("search_after") pagination. Encodes the sort-key
 * values of the last returned row; clients must treat it as opaque.
 */
public final class Cursor {
  private Cursor() {}

  public static String encode(Object... values) {
    return Base64.getUrlEncoder().withoutPadding()
        .encodeToString(Json.write(List.of(values)).getBytes(StandardCharsets.UTF_8));
  }

  public static List<String> decode(String cursor, int expectedParts) {
    if (cursor == null || cursor.isBlank()) {
      return null;
    }
    try {
      String json = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
      List<?> raw = Json.read(json, List.class);
      if (raw.size() != expectedParts) {
        throw new IllegalArgumentException();
      }
      return raw.stream().map(v -> v == null ? null : v.toString()).toList();
    } catch (RuntimeException e) {
      throw ApiException.badRequest("INVALID_CURSOR", "Malformed pagination cursor");
    }
  }

  public static int limit(Integer requested, int defaultSize, int max) {
    if (requested == null || requested <= 0) {
      return defaultSize;
    }
    return Math.min(requested, max);
  }
}

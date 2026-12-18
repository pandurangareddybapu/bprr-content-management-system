package com.bprr.ecm.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bprr.ecm.common.api.ApiException;
import com.bprr.ecm.common.util.Cursor;
import com.bprr.ecm.common.util.Ids;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CursorTest {

  @Test
  void roundTripsSortKeys() {
    String c = Cursor.encode("2026-12-18T10:00:00Z", "abc");
    assertThat(Cursor.decode(c, 2)).containsExactly("2026-12-18T10:00:00Z", "abc");
  }

  @Test
  void rejectsMalformedCursor() {
    assertThatThrownBy(() -> Cursor.decode("not-a-cursor!!", 2)).isInstanceOf(ApiException.class);
    assertThatThrownBy(() -> Cursor.decode(Cursor.encode("a"), 2)).isInstanceOf(ApiException.class);
  }

  @Test
  void limitIsBounded() {
    assertThat(Cursor.limit(null, 50, 200)).isEqualTo(50);
    assertThat(Cursor.limit(10_000, 50, 200)).isEqualTo(200);
  }

  @Test
  void idsAreUuidV7AndTimeOrdered() {
    Set<UUID> seen = new HashSet<>();
    UUID previous = Ids.newId();
    assertThat(previous.version()).isEqualTo(7);
    for (int i = 0; i < 1000; i++) {
      UUID next = Ids.newId();
      assertThat(seen.add(next)).isTrue();
      assertThat(next.getMostSignificantBits() >>> 16).isGreaterThanOrEqualTo(previous.getMostSignificantBits() >>> 16);
      previous = next;
    }
  }
}

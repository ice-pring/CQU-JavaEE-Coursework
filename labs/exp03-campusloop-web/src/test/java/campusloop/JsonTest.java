package campusloop;

import static org.junit.jupiter.api.Assertions.*;

import campusloop.web.Json;
import java.util.*;
import org.junit.jupiter.api.Test;

// 特殊正文和补充字符经过JSON传输仍保持原值。
final class JsonTest {
  @Test
  void escapesControlsAndQuotes() {
    assertEquals("\"引号\\\"\\\\\\n\\r\\t\\u0000\\u001f\"", Json.encode("引号\"\\\n\r\t\0\u001f"));
  }

  @Test
  void preservesSupplementaryCharacters() {
    assertEquals("\"商品\\ud83d\\udce6\"", Json.encode("商品📦"));
  }

  @Test
  void encodesNestedValues() {
    var values = new LinkedHashMap<String, Object>();
    values.put("ok", true);
    values.put("items", Arrays.asList(1, null, "中文"));
    assertEquals("{\"ok\":true,\"items\":[1,null,\"中文\"]}", Json.encode(values));
  }

  @Test
  void rejectsNonFiniteNumbers() {
    assertThrows(IllegalArgumentException.class, () -> Json.encode(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> Json.encode(Float.POSITIVE_INFINITY));
  }
}

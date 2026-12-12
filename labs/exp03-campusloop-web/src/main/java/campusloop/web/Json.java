package campusloop.web;

import java.util.Map;

// 小型响应只接受标量、映射与列表；字符串统一转义后交由JSON解析器读取。
public final class Json {
  private Json() {}

  public static String encode(Object value) {
    if (value == null) return "null";
    if (value instanceof Boolean) return value.toString();
    if (value instanceof Number number) {
      if (number instanceof Double d && !Double.isFinite(d)
          || number instanceof Float f && !Float.isFinite(f))
        throw new IllegalArgumentException("JSON数值必须有限");
      return number.toString();
    }
    if (value instanceof Map<?, ?> map) {
      var result = new java.util.StringJoiner(",", "{", "}");
      for (var entry : map.entrySet())
        result.add(quote(entry.getKey().toString()) + ":" + encode(entry.getValue()));
      return result.toString();
    }
    if (value instanceof Iterable<?> items) {
      var result = new java.util.StringJoiner(",", "[", "]");
      for (var item : items) result.add(encode(item));
      return result.toString();
    }
    return quote(value.toString());
  }

  private static String quote(String text) {
    var result = new StringBuilder("\"");
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      switch (c) {
        case '"' -> result.append("\\\"");
        case '\\' -> result.append("\\\\");
        case '\n' -> result.append("\\n");
        case '\r' -> result.append("\\r");
        case '\t' -> result.append("\\t");
        default -> {
          if (c < 0x20 || Character.isSurrogate(c)) result.append("\\u%04x".formatted((int) c));
          else result.append(c);
        }
      }
    }
    return result.append('"').toString();
  }
}

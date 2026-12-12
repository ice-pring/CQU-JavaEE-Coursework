package labgate.cli;

import java.util.ArrayList;
import java.util.List;

/** 按终端显示列宽而非 Java 字符数对齐，避免中文表格错列。 */
public final class DisplayWidth {
  private DisplayWidth() {}

  public static int of(String s) {
    int n = 0;
    for (int cp : s.codePoints().toArray())
      n += wide(cp) ? 2 : Character.getType(cp) == Character.NON_SPACING_MARK ? 0 : 1;
    return n;
  }

  private static boolean wide(int c) {
    return c >= 0x1100
        && (c <= 0x115f
            || c >= 0x2e80 && c <= 0xa4cf
            || c >= 0xac00 && c <= 0xd7af
            || c >= 0xf900 && c <= 0xfaff
            || c >= 0xfe10 && c <= 0xfe6f
            || c >= 0xff01 && c <= 0xff60
            || c >= 0x1f300);
  }

  public static String fit(String s, int width) {
    StringBuilder out = new StringBuilder();
    int n = 0;
    if (of(s) > width) {
      for (int cp : s.codePoints().toArray()) {
        int w = wide(cp) ? 2 : 1;
        if (n + w > width - 1) break;
        out.appendCodePoint(cp);
        n += w;
      }
      out.append('…');
      n++;
    } else {
      out.append(s);
      n = of(s);
    }
    return out + " ".repeat(Math.max(0, width - n));
  }

  /** 按显示列宽换行，完整保留鉴权依据，不用省略号截断证据。 */
  public static List<String> wrap(String text, int width) {
    if (width < 2) throw new IllegalArgumentException("Wrap width must be at least two");
    List<String> lines = new ArrayList<>();
    StringBuilder line = new StringBuilder();
    int columns = 0;
    for (int cp : text.codePoints().toArray()) {
      int cell = wide(cp) ? 2 : Character.getType(cp) == Character.NON_SPACING_MARK ? 0 : 1;
      if (cp == '\n' || columns + cell > width) {
        lines.add(line.toString());
        line.setLength(0);
        columns = 0;
        if (cp == '\n') continue;
      }
      line.appendCodePoint(cp);
      columns += cell;
    }
    if (!line.isEmpty() || lines.isEmpty()) lines.add(line.toString());
    return List.copyOf(lines);
  }
}

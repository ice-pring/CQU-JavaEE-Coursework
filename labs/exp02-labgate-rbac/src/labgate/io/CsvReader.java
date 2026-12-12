package labgate.io;

import java.io.*;
import java.util.*;
import labgate.core.AppException;

/** 支持流起始 BOM、引号、转义双引号、CRLF 和引用字段内换行；拒绝未闭合引号。 */
public final class CsvReader implements AutoCloseable {
  private final PushbackReader reader;
  private boolean beginning = true;

  public CsvReader(Reader reader) {
    this.reader = new PushbackReader(reader, 1);
  }
  /** 先处理流起始BOM，再进入字段词法判断，使带引号的首个表头保持正确。 */
  public List<String> read() throws IOException {
    List<String> fields = new ArrayList<>();
    StringBuilder field = new StringBuilder();
    boolean quoted = false, closed = false, started = false, any = false;
    while (true) {
      int value = reader.read();
      if (beginning) {
        beginning = false;
        if (value == '\uFEFF') value = reader.read();
      }
      if (value < 0) {
        if (quoted) throw new AppException("CSV_FORMAT", "CSV 引号未闭合。");
        if (!any && fields.isEmpty() && field.isEmpty()) return null;
        fields.add(field.toString());
        return List.copyOf(fields);
      }
      any = true;
      char ch = (char) value;
      if (quoted) {
        if (ch == '"') {
          int next = reader.read();
          // 连续双引号属于字段内容；闭合引号后的字符交回外层判断分隔符。
          if (next == '"') field.append('"');
          else {
            quoted = false;
            closed = true;
            if (next >= 0) reader.unread(next);
          }
        } else field.append(ch);
      } else if (ch == ',') {
        fields.add(field.toString());
        field.setLength(0);
        started = false;
        closed = false;
      } else if (ch == '\n' || ch == '\r') {
        if (ch == '\r') {
          int n = reader.read();
          if (n >= 0 && n != '\n') reader.unread(n);
        }
        fields.add(field.toString());
        return List.copyOf(fields);
      } else if (ch == '"') {
        if (started || closed) throw new AppException("CSV_FORMAT", "CSV 引号位置无效。");
        quoted = true;
        started = true;
      } else {
        if (closed) throw new AppException("CSV_FORMAT", "闭合引号后应为分隔符或换行。");
        field.append(ch);
        started = true;
      }
      // 已完成的字段之外仍有一个待结束字段，100个分隔符就意味着至少101列。
      if (field.length() > 4096 || fields.size() >= 100)
        throw new AppException("CSV_LIMIT", "CSV 单元格或字段数超过限制。");
    }
  }

  public void close() throws IOException {
    reader.close();
  }
}

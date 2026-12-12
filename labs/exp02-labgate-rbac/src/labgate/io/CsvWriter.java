package labgate.io;

import java.io.*;
import java.util.*;

public final class CsvWriter implements ReportWriter {
  private final Writer writer;

  public CsvWriter(Writer writer) {
    this.writer = Objects.requireNonNull(writer);
  }

  public static void row(Writer writer, String... values) throws IOException {
    new FormulaSafeReportWriter(new CsvWriter(writer)).writeRow(values);
  }

  @Override
  public void writeRow(String... values) throws IOException {
    List<String> out = new ArrayList<>();
    for (String value : values) {
      String v = value == null ? "" : value;
      if (v.indexOf(',') >= 0
          || v.indexOf('"') >= 0
          || v.indexOf('\n') >= 0
          || v.indexOf('\r') >= 0) v = "\"" + v.replace("\"", "\"\"") + "\"";
      out.add(v);
    }
    writer.write(String.join(",", out));
    writer.write("\r\n");
  }

  @Override
  public void close() throws IOException {
    writer.close();
  }
}

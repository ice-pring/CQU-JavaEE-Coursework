package campusloop.jobs;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;

// BOM便于本地表格软件识别中文；每个字段完整引号转义并使用CRLF。
public final class CsvReportWriter implements ReportWriter {
  private final Writer writer;

  public CsvReportWriter(OutputStream output) throws IOException {
    writer = new OutputStreamWriter(output, StandardCharsets.UTF_8);
    writer.write('\ufeff');
  }

  @Override
  public void header(List<String> cells) throws IOException {
    write(cells);
  }

  @Override
  public void row(List<String> cells) throws IOException {
    write(cells);
  }

  // 采用统一的字段转义，保留字段内的引号、逗号和换行。
  private void write(List<String> cells) throws IOException {
    for (int i = 0; i < cells.size(); i++) {
      if (i > 0) writer.write(',');
      writer.write('"');
      writer.write(cells.get(i).replace("\"", "\"\""));
      writer.write('"');
    }
    writer.write("\r\n");
  }

  @Override
  public void close() throws IOException {
    writer.close();
  }
}

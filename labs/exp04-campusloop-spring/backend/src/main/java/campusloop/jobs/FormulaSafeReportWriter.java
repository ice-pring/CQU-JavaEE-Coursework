package campusloop.jobs;

import java.io.IOException;
import java.util.List;

// 对公式起始文本增加制表前缀，再交由CSV层完整引用和转义。
public final class FormulaSafeReportWriter implements ReportWriter {
  private final ReportWriter delegate;

  public FormulaSafeReportWriter(ReportWriter delegate) {
    this.delegate = delegate;
  }

  // 检查首个有效字符及控制字符，处理公式起始文本后，再交由CSV组件做完整转义。
  // 预处理可能被表格软件解释成公式的文本，原业务字段保持原值。
  private static String literal(String text) {
    int index = 0;
    while (index < text.length() && Character.isWhitespace(text.charAt(index))) index++;
    boolean control = !text.isEmpty() && "\t\r\n".indexOf(text.charAt(0)) >= 0;
    boolean formula = index < text.length() && "=+-@＝＋－＠".indexOf(text.charAt(index)) >= 0;
    return control || formula ? "\t" + text : text;
  }

  @Override
  public void header(List<String> cells) throws IOException {
    delegate.header(cells.stream().map(FormulaSafeReportWriter::literal).toList());
  }

  @Override
  public void row(List<String> cells) throws IOException {
    delegate.row(cells.stream().map(FormulaSafeReportWriter::literal).toList());
  }

  @Override
  public void close() throws IOException {
    delegate.close();
  }
}

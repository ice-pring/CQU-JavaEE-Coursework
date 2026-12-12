package labgate.io;

import java.io.IOException;

/** 在CSV转义前处理可能被电子表格解释为公式的单元格内容。 */
public final class FormulaSafeReportWriter extends ReportWriterDecorator {
  public FormulaSafeReportWriter(ReportWriter delegate) {
    super(delegate);
  }

  @Override
  public void writeRow(String... values) throws IOException {
    String[] safe = values.clone();
    for (int i = 0; i < safe.length; i++) {
      String v = safe[i] == null ? "" : safe[i];
      String stripped = v.stripLeading();
      if ((!stripped.isEmpty() && "=+-@".indexOf(stripped.charAt(0)) >= 0)
          || v.startsWith("\t")
          || v.startsWith("\r")
          || v.startsWith("\n")) v = "'" + v;
      safe[i] = v;
    }
    delegate.writeRow(safe);
  }
}

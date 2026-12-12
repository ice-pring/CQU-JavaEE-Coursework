package labgate.io;

import java.io.IOException;

/** 在委托写入成功后累计记录数，按配置扣除表头行数。 */
public final class CountingReportWriter extends ReportWriterDecorator {
  private long rows;
  private final int headerRows;

  public CountingReportWriter(ReportWriter delegate, int headerRows) {
    super(delegate);
    if (headerRows < 0) throw new IllegalArgumentException("Negative header count");
    this.headerRows = headerRows;
  }

  @Override
  public void writeRow(String... values) throws IOException {
    delegate.writeRow(values);
    rows++;
  }

  public long dataRows() {
    return Math.max(0, rows - headerRows);
  }
}

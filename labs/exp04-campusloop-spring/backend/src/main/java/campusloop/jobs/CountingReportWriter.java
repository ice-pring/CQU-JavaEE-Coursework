package campusloop.jobs;

import java.io.IOException;
import java.util.List;

// 只有下层成功完成整行写入后计数，失败的临时文件由任务生命周期收尾。
public final class CountingReportWriter implements ReportWriter {
  private final ReportWriter delegate;
  private int rows;

  public CountingReportWriter(ReportWriter delegate) {
    this.delegate = delegate;
  }

  @Override
  public void header(List<String> cells) throws IOException {
    delegate.header(cells);
  }

  @Override
  // 先写入一行，写成功后才把它计入已输出的数据行数。
  public void row(List<String> cells) throws IOException {
    delegate.row(cells);
    rows++;
  }

  public int rows() {
    return rows;
  }

  @Override
  public void close() throws IOException {
    delegate.close();
  }
}

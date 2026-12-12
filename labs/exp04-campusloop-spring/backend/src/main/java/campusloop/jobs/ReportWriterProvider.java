package campusloop.jobs;

import java.io.IOException;
import java.io.OutputStream;

// 输出协议可替换，任务算法保持固定；默认链按文本、格式和计数职责组合。
@FunctionalInterface
public interface ReportWriterProvider {
  ReportWriter create(OutputStream output) throws IOException;

  static ReportWriterProvider csv() {
    return output -> new FormulaSafeReportWriter(new CsvReportWriter(output));
  }
}

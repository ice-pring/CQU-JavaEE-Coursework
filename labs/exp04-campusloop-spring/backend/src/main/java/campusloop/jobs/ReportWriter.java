package campusloop.jobs;

import java.io.IOException;
import java.util.List;

// 格式输出与文本处理、计数装饰器共用的最小写入协议。
public interface ReportWriter extends AutoCloseable {
  void header(List<String> cells) throws IOException;

  void row(List<String> cells) throws IOException;

  @Override
  void close() throws IOException;
}

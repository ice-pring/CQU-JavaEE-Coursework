package labgate.io;

import java.io.Closeable;
import java.io.IOException;

/** 装饰器模式的共同组件接口；每一层可替代并包装另一个 ReportWriter。 */
public interface ReportWriter extends Closeable {
  void writeRow(String... values) throws IOException;

  @Override
  void close() throws IOException;
}

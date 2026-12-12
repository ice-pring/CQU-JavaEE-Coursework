package labgate.io;

import java.io.IOException;
import java.util.Objects;

/** 装饰器模式：实现统一写入接口，在委托组件外组合附加行为。 */
public abstract class ReportWriterDecorator implements ReportWriter {
  protected final ReportWriter delegate;

  protected ReportWriterDecorator(ReportWriter delegate) {
    this.delegate = Objects.requireNonNull(delegate);
  }

  public void writeRow(String... values) throws IOException {
    delegate.writeRow(values);
  }

  public void close() throws IOException {
    delegate.close();
  }
}

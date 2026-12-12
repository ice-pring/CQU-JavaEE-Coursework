package labgate.core;

import java.util.logging.Logger;

/** 强引用保留日志实例，避免 JDK 弱引用回收后重新启用默认控制台处理器。 */
public final class AppLog {
  private AppLog() {}

  public static final Logger LOGGER = Logger.getLogger("labgate");
}

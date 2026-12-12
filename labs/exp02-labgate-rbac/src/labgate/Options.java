package labgate;

import java.nio.file.*;
import labgate.core.AppException;

/** 解析运行模式、数据根目录及终端展示选项。 */
public record Options(boolean demo, boolean noColor, boolean noAnimation, boolean help, Path root) {
  public static Options parse(String[] args) {
    boolean demo = false, noColor = false, noAnimation = false, help = false;
    Path root = Path.of("").toAbsolutePath();
    try {
      for (int i = 0; i < args.length; i++) {
        switch (args[i]) {
          case "--demo" -> demo = true;
          case "--no-color" -> noColor = true;
          case "--no-animation" -> noAnimation = true;
          case "--help" -> help = true;
          case "--root" -> {
            if (++i >= args.length) throw new AppException("ARGUMENT", "--root 需要目录参数。");
            root = Path.of(args[i]);
          }
          default -> throw new AppException("ARGUMENT", "未知参数：" + args[i]);
        }
      }
    } catch (InvalidPathException e) {
      throw new AppException("ARGUMENT", "数据根目录不是有效路径。");
    }
    return new Options(demo, noColor, noAnimation, help, root.toAbsolutePath().normalize());
  }
}

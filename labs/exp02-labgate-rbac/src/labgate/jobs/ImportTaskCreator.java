package labgate.jobs;

import java.nio.file.Path;

public final class ImportTaskCreator extends TaskCreator {
  public String kind() {
    return "IMPORT_ASSETS";
  }

  public String permission() {
    return "asset:import";
  }

  protected BackgroundTask createTask(TaskContext c, String input) {
    String path = input.strip();
    if (path.length() >= 2 && path.startsWith("\"") && path.endsWith("\""))
      path = path.substring(1, path.length() - 1);
    labgate.core.Checks.require(!path.isBlank(), "IMPORT_PATH", "请输入本机 CSV 文件路径。");
    return new ImportAssetsTask(c, Path.of(path));
  }
}

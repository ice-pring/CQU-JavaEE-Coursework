package labgate.cli;

/** 命令模式：将菜单标识、显示条件和执行行为封装为同一个命令对象。 */
public interface CliCommand {
  String key();

  String label();

  String permission();

  default String menuPermission() {
    return "";
  }

  default boolean visible(java.util.Set<String> permissions) {
    return (permission().isEmpty() || permissions.contains(permission()))
        && (menuPermission().isEmpty() || permissions.contains(menuPermission()));
  }

  void execute(CliContext context);
}

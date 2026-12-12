package labgate.cli;

import java.util.function.Consumer;

public record ActionCommand(
    String key, String label, String permission, String menuPermission, Consumer<CliContext> action)
    implements CliCommand {
  public ActionCommand(String key, String label, String permission, Consumer<CliContext> action) {
    this(key, label, permission, "", action);
  }

  public void execute(CliContext context) {
    action.accept(context);
  }
}

package campusloop.ui;

/** 命令接口：调用者不需要知道具体接收者和执行方式。 */
@FunctionalInterface
public interface MenuCommand {
    boolean execute();
}

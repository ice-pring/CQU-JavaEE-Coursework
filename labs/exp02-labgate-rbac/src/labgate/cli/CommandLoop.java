package labgate.cli;

import java.util.*;
import java.util.logging.*;
import labgate.core.*;
import labgate.domain.*;

public final class CommandLoop {
  private final CliContext c;
  private final List<CliCommand> commands = Menus.commands();

  public CommandLoop(CliContext context) {
    c = context;
  }

  public void run() {
    try {
      while (true) {
        try {
          if (c.session == null) {
            if (!loginMenu()) break;
          } else {
            if (!mainMenu()) break;
          }
        } catch (AppException error) {
          c.view.problem(error);
          if (error.code().equals("ACCOUNT_DISABLED")) c.session = null;
          if (error.code().startsWith("DATABASE")) {
            try {
              if (c.view.ask("回车检查连接 / q 安全退出（不会自动重试原操作）").equalsIgnoreCase("q")) break;
            } catch (ConsoleView.EndOfInput end) {
              break;
            }
          }
        } catch (ConsoleView.EndOfInput end) {
          break;
        } catch (RuntimeException error) {
          labgate.core.AppLog.LOGGER.log(Level.SEVERE, "CLI request failed", error);
          c.view.error("操作失败，详细原因已写入运行日志。");
        }
      }
    } finally {
      c.session = null;
      c.view.line("正在安全结束后台任务并关闭数据库……");
    }
  }

  private boolean loginMenu() {
    c.view.title("登录 / JDBC 数据会在退出后保留");
    c.view.line("1 登录" + (c.demo ? "   2 演示账号说明" : "") + "   h 帮助   0 退出");
    String op = c.view.ask("请选择");
    if (op.equals("0")) return false;
    if (op.equalsIgnoreCase("h") || op.equals("?")) {
      HelpScreen.show(c.view, Set.of(), false, c.demo);
      return true;
    }
    if (op.equals("2") && c.demo) {
      c.view.table(
          new String[] {"账号", "身份", "范围"},
          new int[] {12, 20, 28},
          List.of(
              new String[] {"lin", "林同学", "本人申请"},
              new String[] {"xia", "夏同学", "本人申请 / L002 归属"},
              new String[] {"zhou", "周老师", "L001 实验室"},
              new String[] {"chen", "陈老师", "L002 实验室"},
              new String[] {"admin", "权限管理员", "用户、角色、授权"},
              new String[] {"audit", "审计员", "全局只读审计"}));
      c.view.line("演示口令统一为 Demo123!，仅用于隔离的演示数据。");
      return true;
    }
    Checks.require(op.equals("1"), "INVALID_INPUT", "请选择列出的编号。");
    String name = c.view.ask("用户名");
    char[] pass = c.view.password("口令");
    try {
      c.session = c.app.security.login(name, pass);
      c.view.success("登录成功。");
    } finally {
      Arrays.fill(pass, '\0');
    }
    return true;
  }

  private boolean mainMenu() {
    User user = c.app.security.identity(c.session);
    for (String message : c.app.inbox.drain(user.id()))
      c.view.line(c.view.style.gold("通知 · " + message));
    Set<String> caps = c.app.security.capabilities(c.session);
    c.view.title(user.name() + " / " + user.id());
    c.view.line(c.view.style.dim("当前角色：" + String.join("、", c.app.security.selfRoles(c.session))));
    c.view.line(c.view.style.dim("JDBC 持久化 · " + c.app.jobs.runningCount() + " 个后台任务正在执行"));
    for (CliCommand cmd : commands) {
      if (Menus.visible(cmd, caps))
        c.view.line(c.view.style.cyan(DisplayWidth.fit(cmd.key() + ".", 4)) + " " + cmd.label());
    }
    c.view.line("h. 帮助中心     0. 退出登录     q. 退出程序");
    String op = c.view.ask("请选择");
    if (op.equalsIgnoreCase("h") || op.equals("?")) {
      HelpScreen.show(c.view, caps, true, c.demo);
      return true;
    }
    if (op.equals("q")) {
      logoutSafely();
      return false;
    }
    if (op.equals("0")) {
      logoutSafely();
      return true;
    }
    CliCommand command =
        commands.stream()
            .filter(x -> x.key().equals(op))
            .findFirst()
            .orElseThrow(() -> new AppException("INVALID_INPUT", "请输入有效菜单编号。"));
    command.execute(c);
    if (Set.of("9", "a", "b").contains(op)) c.view.ask("回车返回主菜单");
    return true;
  }

  private void logoutSafely() {
    try {
      c.app.security.logout(c.session);
    } catch (RuntimeException error) {
      labgate.core.AppLog.LOGGER.log(
          Level.WARNING, "Local session ended; logout audit failed", error);
      c.view.error("本机会话已结束；退出审计未能写入，请检查运行日志。");
    } finally {
      c.session = null;
    }
  }
}

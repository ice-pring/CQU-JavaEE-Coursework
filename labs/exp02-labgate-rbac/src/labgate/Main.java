package labgate;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.logging.*;
import labgate.cli.*;
import labgate.core.*;

public final class Main {
  private Main() {}

  public static void main(String[] args) {
    System.setOut(
        new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
    System.setErr(
        new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8));
    Options options;
    try {
      options = Options.parse(args);
    } catch (AppException e) {
      System.err.println("参数错误：" + e.getMessage());
      System.exit(2);
      return;
    }
    if (options.help()) {
      HelpScreen.commandLine();
      return;
    }
    ConsoleView view = new ConsoleView(options.noColor());
    FileHandler file = null;
    int exit = 0;
    Logger logger = AppLog.LOGGER;
    try {
      Files.createDirectories(options.root().resolve("logs"));
      logger.setUseParentHandlers(false);
      logger.setLevel(Level.INFO);
      file =
          new FileHandler(
              options.root().resolve("logs/labgate-%g.log").toString(), 1_000_000, 3, true);
      file.setEncoding("UTF-8");
      file.setFormatter(new SimpleFormatter());
      logger.addHandler(file);
      StartupScreen.show(view, options.demo(), options.noAnimation());
      try (App app = new App(options.root(), options.demo())) {
        if (app.security.needsBootstrap()) {
          view.title("首次初始化");
          String username = view.ask("首个管理员用户名"), name = view.ask("显示姓名");
          char[] password = view.password("设置口令，至少 8 位");
          try {
            app.security.bootstrap(username, name, password);
          } finally {
            Arrays.fill(password, '\0');
          }
        }
        new CommandLoop(new CliContext(app, view, options.demo())).run();
      }
      view.success("已退出 LabGate；数据已保存。");
    } catch (ConsoleView.EndOfInput ignored) {
      view.line("输入结束。");
    } catch (AppException e) {
      logger.log(Level.SEVERE, e.code(), e);
      view.error(e.getMessage());
      exit = 1;
    } catch (IOException | RuntimeException e) {
      logger.log(Level.SEVERE, "Startup failed", e);
      view.error("启动失败，请检查数据目录和运行日志。");
      exit = 1;
    } finally {
      if (file != null) {
        logger.removeHandler(file);
        file.close();
      }
    }
    if (exit != 0) System.exit(exit);
  }
}

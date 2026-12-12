package labgate.cli;

import java.util.*;
import labgate.core.*;

/** 按当前权限提供帮助目录、主题检索与字段说明。 */
public final class HelpScreen {
  private HelpScreen() {}

  public static void show(
      ConsoleView view, Set<String> capabilities, boolean signedIn, boolean demo) {
    List<HelpCatalog.Topic> topics = HelpCatalog.recommended(capabilities, signedIn, demo);
    String heading = signedIn ? "当前身份的操作指南" : "入门与常见问题";
    int page = 0, pageSize = Math.max(5, view.height - 12);
    while (true) {
      view.page();
      view.title("帮助中心 / " + heading);
      int from = page * pageSize, to = Math.min(topics.size(), from + pageSize);
      for (int i = from; i < to; i++)
        view.line(
            view.style.cyan(DisplayWidth.fit((i + 1) + ".", 4)) + " " + topics.get(i).title());
      if (topics.isEmpty()) view.line(view.style.dim("未找到匹配主题，可换个关键词。"));
      view.line(view.style.dim("字段中输入 ? 可就地查看说明；阅读后继续填写。"));
      if (topics.size() > pageSize)
        view.line(
            "目录页 "
                + (page + 1)
                + "/"
                + ((topics.size() + pageSize - 1) / pageSize)
                + " · n 下一页 / p 上一页");
      String value = view.ask("编号 / /关键词 / a 全目录 / r 推荐 / 0 返回");
      if (value.equals("0") || value.isEmpty()) return;
      if (value.equals("n") && to < topics.size()) {
        page++;
        continue;
      }
      if (value.equals("p") && page > 0) {
        page--;
        continue;
      }
      if (value.equals("a")) {
        topics = HelpCatalog.all();
        heading = "完整目录";
        page = 0;
        continue;
      }
      if (value.equals("r")) {
        topics = HelpCatalog.recommended(capabilities, signedIn, demo);
        heading = "推荐目录";
        page = 0;
        continue;
      }
      if (value.startsWith("/")) {
        String query = value.substring(1).strip();
        if (query.isEmpty()) continue;
        try {
          Checks.text(query, "帮助搜索", 80);
        } catch (AppException error) {
          view.problem(error);
          view.ask("回车继续");
          continue;
        }
        topics = HelpCatalog.search(query);
        heading =
            "搜索“" + DisplayWidth.fit(query, Math.min(28, view.width - 24)).stripTrailing() + "”";
        page = 0;
        continue;
      }
      try {
        int index = Integer.parseInt(value) - 1;
        if (index >= 0 && index < topics.size()) {
          read(view, topics.get(index));
          continue;
        }
      } catch (NumberFormatException ignored) {
      }
      view.error("请选择目录编号，或用 /关键词 搜索。");
      view.ask("回车继续");
    }
  }

  private static void read(ConsoleView view, HelpCatalog.Topic topic) {
    List<String> lines = new ArrayList<>();
    for (String line : topic.body().split("\\R"))
      lines.addAll(DisplayWidth.wrap(line.replace("`", ""), view.width - 4));
    int size = Math.max(6, view.height - 10), page = 0;
    while (true) {
      view.page();
      view.title(topic.title());
      int from = page * size, to = Math.min(lines.size(), from + size);
      lines.subList(from, to).forEach(view::line);
      view.line(
          view.style.dim(
              "说明页 " + (page + 1) + "/" + Math.max(1, (lines.size() + size - 1) / size)));
      String value = view.ask("j 下一页 / k 上一页 / 0 返回目录");
      if (value.equals("0") || value.isEmpty()) return;
      if (value.equals("j") && to < lines.size()) page++;
      else if (value.equals("k") && page > 0) page--;
    }
  }

  public static void commandLine() {
    System.out.println("LabGate / 校园实验室权限与借用");
    System.out.println("  --demo           使用隔离演示数据；数据会保留");
    System.out.println("  --no-color       普通文字输出");
    System.out.println("  --no-animation   完整静态启动页");
    System.out.println("  --root <目录>    指定数据、日志和导出的根目录");
    System.out.println("  --help           显示参数并退出，不连接数据库");
    System.out.println("启动：powershell -ExecutionPolicy Bypass -File .\\run.ps1 --demo");
    System.out.println("启动器选项：-Rebuild 强制编译；-InPlace 留在原标签页并沿用原字体。");
    System.out.println("登录页或主菜单输入 h / ? 打开帮助；支持说明的字段可输入 ?。");
    System.out.println("离线文档：help/使用指南.html；字体配置：tools/install-terminal-profile.ps1");
  }
}

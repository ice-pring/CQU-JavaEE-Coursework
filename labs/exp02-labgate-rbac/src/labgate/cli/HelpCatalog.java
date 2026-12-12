package labgate.cli;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** 同一份 Markdown 内容用于离线文档和程序内帮助，避免两份操作说明互相漂移。 */
public final class HelpCatalog {
  public record Topic(String id, String title, String body) {}

  private static final List<Topic> TOPICS = load();
  private static final Map<String, String> COMMANDS =
      Map.of(
          "borrow",
          "3",
          "workflow",
          "4",
          "governance",
          "8",
          "compare",
          "8",
          "export",
          "6",
          "import",
          "7",
          "jobs",
          "5",
          "audit",
          "a");

  private HelpCatalog() {}

  private static List<Topic> load() {
    try (InputStream source = HelpCatalog.class.getResourceAsStream("/help.md")) {
      if (source == null) throw new IOException("help.md missing");
      String text = new String(source.readAllBytes(), StandardCharsets.UTF_8);
      List<Topic> topics = new ArrayList<>();
      String id = null, title = null;
      StringBuilder body = new StringBuilder();
      for (String line : text.split("\\R")) {
        if (line.startsWith("## ")) {
          if (id != null) topics.add(new Topic(id, title, body.toString().strip()));
          String[] heading = line.substring(3).split(" ", 2);
          if (heading.length != 2) throw new IOException("Invalid help heading");
          id = heading[0];
          title = heading[1];
          body.setLength(0);
        } else if (id != null) body.append(line).append('\n');
      }
      if (id != null) topics.add(new Topic(id, title, body.toString().strip()));
      if (topics.isEmpty()) throw new IOException("Empty help catalog");
      return List.copyOf(topics);
    } catch (IOException e) {
      throw new java.io.UncheckedIOException("Cannot load built-in help", e);
    }
  }

  public static List<Topic> all() {
    return TOPICS;
  }

  public static List<Topic> recommended(Set<String> capabilities, boolean signedIn, boolean demo) {
    Map<String, CliCommand> commands = new HashMap<>();
    Menus.commands().forEach(command -> commands.put(command.key(), command));
    return TOPICS.stream()
        .filter(t -> demo || !t.id().equals("accounts"))
        .filter(
            t ->
                !COMMANDS.containsKey(t.id())
                    || signedIn
                        && commands.containsKey(COMMANDS.get(t.id()))
                        && Menus.visible(commands.get(COMMANDS.get(t.id())), capabilities))
        .toList();
  }

  public static List<Topic> search(String query) {
    String needle = query.strip().toLowerCase(Locale.ROOT);
    return TOPICS.stream()
        .filter(
            t ->
                (t.id() + " " + t.title() + " " + t.body())
                    .toLowerCase(Locale.ROOT)
                    .contains(needle))
        .toList();
  }

  public static List<String> hint(String prompt) {
    if (prompt.contains("权限编码"))
      return List.of(
          "权限编码区分操作能力，例如 loan:read、loan:approve、asset:manage。",
          "请输入编码而非中文名称；具体对象是否可操作，还取决于授权范围与业务状态。");
    if (prompt.contains("范围 OWN"))
      return List.of(
          "OWN 本人记录；LAB 明确负责的实验室；ALL 当前权限的全部同类型目标；ASSET 指定设备。", "归属实验室不等于负责实验室。范围必须与权限的目标类型相容。");
    if (prompt.contains("目标类型"))
      return List.of("asset 对应设备，loan 对应借用申请，global 对应系统对象。", "权限与目标类型不相容时会拒绝，不会因具有同名菜单就放行。");
    if (prompt.contains("用户 ID"))
      return List.of("输入用户编号，例如 U002；登录账号 lin 与用户 ID 不是同一字段。", "管理员可在权限治理的用户与角色矩阵中查到编号。");
    if (prompt.contains("角色 ID") || prompt.contains("高级角色 ID"))
      return List.of("输入角色编号，例如 R001，而非角色名称。", "多个角色按提示用半角逗号分隔；只能激活已分配给本人的角色。");
    if (prompt.contains("设备 ID") || prompt.contains("指定设备 ID"))
      return List.of("输入设备编号，例如 E004，可从设备台账查询。", "申请或批准还会检查设备状态；指定设备范围只覆盖这一台设备。");
    if (prompt.contains("申请 ID"))
      return List.of("输入借用申请编号，例如 B001，可从借用记录查询。", "同一设备可能对应多次申请，设备 ID 与申请 ID 不能混用。");
    if (prompt.contains("实验室 ID"))
      return List.of("输入实验室编号，例如 L001 或 L002。", "LAB 范围依据单独维护的负责实验室关系，不由归属自动推导。");
    if (prompt.contains("任务 ID"))
      return List.of("输入提交后台任务后返回的完整编号，通常以 J 开头。", "只能取得本人任务的结果；生成报告后仍会检查当前授权、角色与文件完整性。");
    if (prompt.contains("CSV 文件路径"))
      return List.of("输入 UTF-8 CSV 的本机路径，允许空格和复制地址时附带的成对双引号。", "表头必须为：设备ID,设备名称,实验室ID。整批校验通过才会入库。");
    return List.of();
  }
}

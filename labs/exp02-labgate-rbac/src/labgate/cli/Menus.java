package labgate.cli;

import java.util.*;
import labgate.auth.*;
import labgate.core.*;
import labgate.domain.*;
import labgate.jobs.*;
import labgate.service.*;

/** 前台只负责收集输入与格式化 DTO；授权由应用服务再次执行。 */
public final class Menus {
  private Menus() {}

  /** 帮助推荐与真实菜单使用同一可见性规则，避免说明与当前入口脱节。 */
  public static boolean visible(CliCommand command, Set<String> capabilities) {
    boolean show = command.visible(capabilities);
    if (command.key().equals("4"))
      show =
          capabilities.contains("loan:approve")
              || capabilities.contains("loan:issue")
              || capabilities.contains("loan:return");
    if (!command.menuPermission().isEmpty())
      show &= capabilities.contains(command.menuPermission());
    if (command.key().equals("b"))
      show = capabilities.contains("iam:manage") || capabilities.contains("audit:read");
    return show;
  }

  public static List<CliCommand> commands() {
    return List.of(
        new ActionCommand("1", "设备台账", "asset:read", "menu:lab", Menus::assets),
        new ActionCommand("2", "借用记录", "loan:read", "menu:lab", Menus::loans),
        new ActionCommand(
            "3",
            "申请借用",
            "loan:apply",
            "menu:lab",
            c -> {
              String id = c.app.lab.request(c.session, c.view.ask("设备 ID"), c.view.ask("借用用途"));
              c.view.success("申请已提交：" + id);
            }),
        new ActionCommand("4", "审批与交接", "loan:approve", "menu:lab", Menus::workflow),
        new ActionCommand("5", "后台任务", "job:read", Menus::jobs),
        new ActionCommand(
            "6",
            "生成借用报告",
            "report:export",
            "menu:lab",
            c ->
                c.view.success(
                    "后台任务已提交：" + c.app.jobs.submit(c.session, new ExportTaskCreator(), ""))),
        new ActionCommand(
            "7",
            "导入设备 CSV",
            "asset:import",
            "menu:lab",
            c ->
                c.view.success(
                    "后台任务已提交："
                        + c.app.jobs.submit(
                            c.session, new ImportTaskCreator(), c.view.ask("UTF-8 CSV 文件路径")))),
        new ActionCommand("8", "权限治理", "iam:manage", "menu:admin", Menus::governance),
        new ActionCommand("9", "解释一次授权", "", Menus::explain),
        new ActionCommand("a", "权限与操作审计", "audit:read", Menus::audits),
        new ActionCommand("b", "系统一致性核验", "", Menus::health),
        new ActionCommand("p", "身份与激活角色", "", Menus::profile));
  }

  public static void assets(CliContext c) {
    int page = 0;
    String search = "";
    while (true) {
      String keyword = search;
      List<Asset> values =
          c.app.lab.assets(c.session).stream()
              .filter(
                  x -> keyword.isEmpty() || x.id().contains(keyword) || x.name().contains(keyword))
              .toList();
      page = Math.min(page, Math.max(0, (values.size() - 1) / 8));
      int from = page * 8, to = Math.min(from + 8, values.size());
      c.view.page();
      c.view.title("设备台账 / 当前可见 " + values.size() + " 台");
      c.view.table(
          new String[] {"设备 ID", "设备名称", "实验室", "状态", "版本"},
          new int[] {12, 24, 8, 10, 5},
          values.subList(from, to).stream()
              .map(
                  x ->
                      new String[] {
                        x.id(), x.name(), x.labId(), assetLabel(x.status()), "v" + x.version()
                      })
              .toList());
      c.view.line(
          "第 " + (page + 1) + " / " + Math.max(1, (values.size() + 7) / 8) + " 页 · n 下一页 · p 上一页");
      Set<String> caps = c.app.security.capabilities(c.session);
      c.view.line("f 搜索 · c 清除 · 0 返回" + (caps.contains("asset:manage") ? " · m 管理设备" : ""));
      String op = c.view.ask("操作");
      if (op.equals("0") || op.isEmpty()) return;
      if (op.equals("n")) {
        if (to < values.size()) page++;
        continue;
      }
      if (op.equals("p")) {
        if (page > 0) page--;
        continue;
      }
      if (op.equals("f")) {
        search = c.view.ask("设备 ID 或名称关键词");
        page = 0;
        continue;
      }
      if (op.equals("c")) {
        search = "";
        page = 0;
        continue;
      }
      if (op.equals("m")) {
        String action = c.view.ask("1 新建 / 2 改名 / 3 停用 / 4 启用");
        switch (action) {
          case "1" ->
              c.view.success(
                  "设备已建立："
                      + c.app.lab.createAsset(c.session, c.view.ask("设备名称"), c.view.ask("实验室 ID")));
          case "2" -> {
            c.app.lab.renameAsset(c.session, c.view.ask("设备 ID"), c.view.ask("新名称"));
            c.view.success("设备名称已更新。");
          }
          case "3", "4" -> {
            c.app.lab.assetStatus(c.session, c.view.ask("设备 ID"), action.equals("4"));
            c.view.success("设备状态已更新。");
          }
          default -> throw new AppException("INVALID_INPUT", "请选择列出的操作。");
        }
        c.view.ask("回车返回设备台账");
        continue;
      }
      c.view.error("请输入列出的操作。");
    }
  }

  private static String assetLabel(String state) {
    return Map.of("AVAILABLE", "可借用", "RESERVED", "已预留", "BORROWED", "借用中", "DISABLED", "已停用")
        .getOrDefault(state, state);
  }

  public static void loans(CliContext c) {
    int page = 0;
    String search = "";
    while (true) {
      String keyword = search;
      List<Loan> values =
          c.app.lab.loans(c.session).stream()
              .filter(
                  l ->
                      keyword.isEmpty()
                          || l.id().contains(keyword)
                          || l.assetId().contains(keyword)
                          || l.purpose().contains(keyword))
              .sorted(Comparator.comparing(Loan::created).thenComparing(Loan::id).reversed())
              .toList();
      page = Math.min(page, Math.max(0, (values.size() - 1) / 8));
      int start = page * 8, end = Math.min(start + 8, values.size());
      c.view.page();
      c.view.title("借用记录 / 当前可见 " + values.size() + " 条");
      c.view.table(
          new String[] {"申请 ID", "设备", "申请人", "实验室", "状态"},
          new int[] {12, 12, 12, 8, 10},
          values.subList(start, end).stream()
              .map(
                  l ->
                      new String[] {
                        l.id(), l.assetId(), l.ownerId(), l.labId(), LoanStates.label(l.status())
                      })
              .toList());
      c.view.line(
          "第 "
              + (page + 1)
              + " / "
              + Math.max(1, (values.size() + 7) / 8)
              + " 页 · n 下一页 · p 上一页 · f 搜索 · c 清除");
      String id = c.view.ask("输入申请 ID 查看详情，0 返回");
      if (id.equals("0") || id.isEmpty()) return;
      if (id.equals("n")) {
        if (end < values.size()) page++;
        continue;
      }
      if (id.equals("p")) {
        if (page > 0) page--;
        continue;
      }
      if (id.equals("f")) {
        search = c.view.ask("申请 ID、设备 ID 或用途关键词");
        page = 0;
        continue;
      }
      if (id.equals("c")) {
        search = "";
        page = 0;
        continue;
      }
      Loan loan = c.app.lab.detail(c.session, id);
      c.view.title("申请详情 / " + loan.id());
      c.view.line("设备 " + loan.assetId() + " · 所属 " + loan.labId() + " · 申请人 " + loan.ownerId());
      c.view.line("用途：" + loan.purpose());
      c.view.line("状态：" + LoanStates.label(loan.status()) + " · 内容版本 v" + loan.version());
      c.view.line("路径：提交 → 审批 → 领用 → 归还");
      c.view.line("创建：" + loan.created());
      if (loan.ownerId().equals(c.session.userId())
          && Set.of("SUBMITTED", "APPROVED").contains(loan.status())) {
        if (c.view.confirm("取消本人的此项申请")) {
          c.app.lab.cancel(c.session, id);
          c.view.success("申请已取消。");
        }
      } else c.view.ask("回车返回借用列表");
    }
  }

  public static void workflow(CliContext c) {
    String action = c.view.ask("1 批准 / 2 驳回 / 3 领用 / 4 归还 / 0 返回");
    if (action.equals("0") || action.isEmpty()) return;
    String id = c.view.ask("申请 ID");
    if (!c.view.confirm("确认本次操作")) return;
    switch (action) {
      case "1" -> c.app.lab.approve(c.session, id);
      case "2" -> c.app.lab.reject(c.session, id);
      case "3" -> c.app.lab.issue(c.session, id);
      case "4" -> c.app.lab.giveBack(c.session, id);
      default -> throw new AppException("INVALID_INPUT", "操作编号无效。");
    }
    c.view.success("状态已更新。");
  }

  public static void jobs(CliContext c) {
    while (true) {
      var list = c.app.jobs.list(c.session);
      c.view.page();
      c.view.title("后台任务 / " + c.app.jobs.runningCount() + " 个工作线程正在执行");
      List<String[]> rows =
          list.stream()
              .skip(Math.max(0, list.size() - Math.min(12, Math.max(4, (c.view.height - 10) / 2))))
              .map(
                  j ->
                      new String[] {
                        j.id(),
                        jobName(j.kind()),
                        jobLabel(j.status()),
                        j.total() == 0
                            ? String.valueOf(j.processed())
                            : j.processed() + "/" + j.total()
                      })
              .toList();
      c.view.table(new String[] {"任务 ID", "类型", "状态", "进度"}, new int[] {12, 18, 10, 14}, rows);
      c.view.line("1 详情 / 2 取结果 / 3 取消 / 4 核验报告 / r 刷新 / 0 返回");
      String op = c.view.ask("操作");
      if (op.equals("0") || op.isEmpty()) return;
      if (op.equals("r")) continue;
      String id = c.view.ask("任务 ID");
      try {
        switch (op) {
          case "1" -> {
            JobView j = c.app.jobs.detail(c.session, id);
            c.view.line(j.detail());
            c.view.line(
                "提交人 " + j.ownerId() + " · 创建于 " + j.created() + " · 授权 v" + j.policyVersion());
          }
          case "2" -> c.view.success(c.app.jobs.result(c.session, id));
          case "3" -> {
            c.app.jobs.cancel(c.session, id);
            c.view.success("已请求取消；最终结果请刷新任务状态。");
          }
          case "4" -> ReportVerificationView.show(c.view, c.app.jobs.verifyResult(c.session, id));
          default -> throw new AppException("INVALID_INPUT", "操作编号无效。");
        }
      } catch (AppException error) {
        recover(c, error);
      }
      c.view.ask("回车返回任务列表");
    }
  }

  private static String jobName(String code) {
    return code.equals("IMPORT_ASSETS") ? "设备台账导入" : "借用报告导出";
  }

  private static String jobLabel(String code) {
    return Map.of(
            "QUEUED",
            "排队中",
            "RUNNING",
            "执行中",
            "SUCCEEDED",
            "已完成",
            "FAILED",
            "失败",
            "CANCELLED",
            "已取消")
        .getOrDefault(code, code);
  }

  public static void profile(CliContext c) {
    User u = c.app.security.identity(c.session);
    c.view.title("当前身份 / " + u.name());
    c.view.line("用户 ID：" + u.id() + " · 归属实验室：" + u.labId());
    c.view.line("激活角色：" + c.app.security.selfRoles(c.session));
    c.view.line("1 激活当前分配的全部角色 / 2 选择激活角色 / 3 修改本人口令 / 0 返回");
    String op = c.view.ask("操作");
    if (op.equals("1")) c.session = c.app.security.activateAll(c.session);
    else if (op.equals("2")) {
      String raw = c.view.ask("角色 ID，多个用逗号分隔；留空表示不激活任何角色");
      Set<String> roles =
          raw.isBlank() ? Set.of() : new HashSet<>(Arrays.asList(raw.split("\\s*,\\s*")));
      c.session = c.app.security.activate(c.session, roles);
    } else if (op.equals("3")) {
      char[] old = c.view.password("原口令"), fresh = c.view.password("新口令");
      try {
        c.app.security.changePassword(c.session, old, fresh);
        c.view.success("口令已更新。");
      } finally {
        Arrays.fill(old, '\0');
        Arrays.fill(fresh, '\0');
      }
    }
  }

  public static void explain(CliContext c) {
    String permission = c.view.ask("权限编码，例如 loan:approve");
    String kind = c.view.ask("目标类型 asset / loan / global");
    String id = kind.equals("global") ? "system" : c.view.ask("目标 ID");
    Decision d = c.app.security.explainTarget(c.session, permission, kind, id);
    c.view.page();
    c.view.title("授权解释 / 策略 v" + d.policyVersion());
    for (String line : d.trace()) c.view.line(line);
    c.view.line(
        (d.allowed() ? c.view.style.good("允许") : c.view.style.bad("拒绝")) + " · " + d.code());
    c.view.line(c.view.style.dim("授权判定通过后，业务仍会校验设备与申请状态。"));
  }

  public static void audits(CliContext c) {
    int limit = Math.min(12, Math.max(4, (c.view.height - 10) / 2));
    var rows = c.app.security.audits(c.session, limit);
    c.view.page();
    c.view.title("权限与操作审计 / 最近 " + limit + " 条");
    for (var r : rows) {
      c.view.line(
          "#" + r.get(0) + "  " + r.get(2) + " · " + r.get(3) + " · " + r.get(5) + " · 策略 v"
              + r.get(8));
      c.view.line(c.view.style.dim("   " + r.get(6) + " / " + r.get(7)));
    }
    String id = c.view.ask("输入审计编号查看完整证据，0 返回");
    if (!id.isEmpty() && !id.equals("0")) {
      long number;
      try {
        number = Long.parseLong(id);
      } catch (NumberFormatException e) {
        throw new AppException("INVALID_INPUT", "审计编号须为正整数。");
      }
      var evidence = c.app.security.auditDetail(c.session, number);
      c.view.title("审计证据 / #" + number);
      c.view.line(
          "操作者 " + evidence.get(0) + " · 动作 " + evidence.get(1) + " · 目标 " + evidence.get(2));
      c.view.line(
          "结果 " + evidence.get(3) + " · 关联 " + evidence.get(5) + " · 策略 v" + evidence.get(6));
      c.view.line(evidence.get(4));
      for (String line : evidence.get(7).split("\n")) c.view.line(line);
    }
  }

  public static void health(CliContext c) {
    var caps = c.app.security.capabilities(c.session);
    c.view.page();
    c.view.title("一致性核验");
    if (caps.contains("iam:manage")) c.app.security.health(c.session).forEach(c.view::line);
    if (caps.contains("audit:read")) c.app.lab.consistency(c.session).forEach(c.view::line);
    Checks.require(
        caps.contains("iam:manage") || caps.contains("audit:read"),
        "MISSING_PERMISSION",
        "核验需要权限管理或审计权限。");
  }

  public static void governance(CliContext c) {
    while (true) {
      PolicyState p = c.app.security.policy(c.session);
      c.view.page();
      c.view.title("权限治理 / 当前策略 v" + p.version());
      c.view.line("1 用户与角色矩阵        2 新建用户");
      c.view.line("3 新建角色              4 分配或撤销角色");
      c.view.line("5 实验室管理关系        6 授权变更预演");
      c.view.line("7 提交预演              8 角色继承");
      c.view.line("9 角色启停              10 用户启停");
      c.view.line("11 权限定义             12 角色互斥");
      c.view.line("13 保存授权快照         14 快照恢复预演");
      c.view.line("15 删除自定义角色       16 删除自定义权限");
      c.view.line("17 修改用户姓名与归属   18 授权对照");
      c.view.line("0 返回");
      String op = c.view.ask("操作");
      SecurityService s = c.app.security;
      Session actor = c.session;
      try {
        switch (op) {
          case "0", "" -> {
            return;
          }
          case "1" -> matrix(c, p);
          case "2" -> {
            String username = c.view.ask("用户名"),
                name = c.view.ask("姓名"),
                lab = c.view.ask("归属实验室 ID");
            char[] pass = c.view.password("初始口令");
            try {
              c.view.success("已建立用户：" + s.createUser(actor, username, name, lab, pass));
            } finally {
              Arrays.fill(pass, '\0');
            }
          }
          case "3" -> c.view.success("已建立角色：" + s.createRole(actor, c.view.ask("角色名称")));
          case "4" -> {
            String user = c.view.ask("用户 ID"), role = c.view.ask("角色 ID");
            s.assign(actor, user, role, add(c));
            c.view.success("角色分配关系已更新。");
          }
          case "5" -> {
            String user = c.view.ask("用户 ID"), lab = c.view.ask("实验室 ID");
            s.manager(actor, user, lab, add(c));
            c.view.success("管理范围已更新。");
          }
          case "6" -> {
            String role = c.view.ask("角色 ID"), code = c.view.ask("权限编码");
            Scope scope = parseScope(c.view.ask("范围 OWN / LAB / ALL / ASSET"));
            String asset = scope == Scope.ASSET ? c.view.ask("指定设备 ID") : "";
            Grant grant = new Grant(role, code, scope, asset);
            List<Grant> proposed =
                new ArrayList<>(p.grants().stream().filter(g -> g.roleId().equals(role)).toList());
            if (add(c)) proposed.add(grant);
            else Checks.require(proposed.remove(grant), "NOT_FOUND", "没有找到此项精确授权。");
            showPreview(c, s.preview(actor, role, proposed));
          }
          case "7" -> {
            String id = c.view.ask("预演 ID");
            if (c.view.confirm("确认提交授权方案")) {
              s.apply(actor, id);
              c.view.success("方案已提交。");
            }
          }
          case "8" -> {
            String senior = c.view.ask("高级角色 ID"), junior = c.view.ask("被继承角色 ID");
            s.inheritance(actor, senior, junior, add(c));
            c.view.success("继承关系已更新。");
          }
          case "9" -> {
            String id = c.view.ask("角色 ID");
            s.roleEnabled(actor, id, enabled(c));
            c.view.success("角色状态已更新。");
          }
          case "10" -> {
            String id = c.view.ask("用户 ID");
            s.userEnabled(actor, id, enabled(c));
            c.view.success("账号状态已更新。");
          }
          case "11" -> {
            s.permission(
                actor,
                c.view.ask("权限编码"),
                c.view.ask("显示名称"),
                c.view.ask("类型 MENU / OPERATION / RESOURCE / DATA"),
                c.view.ask("目标 SYSTEM / ASSET / LOAN / JOB / USER"));
            c.view.success("权限定义已保存。");
          }
          case "12" -> {
            String a = c.view.ask("角色 A"), b = c.view.ask("角色 B");
            s.conflict(actor, a, b, add(c));
            c.view.success("互斥规则已更新。");
          }
          case "13" ->
              c.view.success("快照已保存：" + s.snapshot(actor, c.view.ask("角色 ID"), c.view.ask("快照说明")));
          case "14" -> {
            var snaps = s.snapshots(actor);
            c.view.table(
                new String[] {"快照 ID", "角色", "说明"},
                new int[] {12, 12, 34},
                snaps.stream().map(r -> new String[] {r.get(0), r.get(1), r.get(2)}).toList());
            String id = c.view.ask("快照 ID，0 返回");
            if (!id.equals("0") && !id.isEmpty()) showPreview(c, s.restorePreview(actor, id));
          }
          case "15" -> {
            String id = c.view.ask("角色 ID");
            if (c.view.confirm("确认删除自定义角色")) {
              s.deleteRole(actor, id);
              c.view.success("角色已删除。");
            }
          }
          case "16" -> {
            String id = c.view.ask("权限编码");
            if (c.view.confirm("确认删除自定义权限")) {
              s.deletePermission(actor, id);
              c.view.success("权限已删除。");
            }
          }
          case "17" -> {
            s.updateUser(actor, c.view.ask("用户 ID"), c.view.ask("显示姓名"), c.view.ask("归属实验室 ID"));
            c.view.success("用户资料已更新，负责实验室关系保持独立。");
          }
          case "18" -> {
            String left = c.view.ask("左侧用户 ID"), right = c.view.ask("右侧用户 ID");
            String permission = c.view.ask("权限编码，例如 loan:read");
            String kind = c.view.ask("目标类型 asset / loan / global");
            String id = kind.equals("global") ? "system" : c.view.ask("目标 ID");
            AuthorizationComparisonView.show(
                c.view, s.compare(actor, left, right, permission, kind, id));
          }
          default -> throw new AppException("INVALID_INPUT", "操作编号无效。");
        }
      } catch (AppException error) {
        recover(c, error);
        c.view.ask("回车返回权限治理");
        continue;
      }
      if (!op.equals("1") && !op.equals("18")) c.view.ask("回车返回权限治理");
    }
  }

  private static void recover(CliContext c, AppException error) {
    if (error.code().startsWith("DATABASE") || error.code().equals("ACCOUNT_DISABLED")) throw error;
    c.view.problem(error);
  }

  private static Scope parseScope(String raw) {
    try {
      return Scope.valueOf(raw.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw new AppException("INVALID_SCOPE", "范围可选 OWN、LAB、ALL、ASSET。");
    }
  }

  private static boolean add(CliContext c) {
    String op = c.view.ask("1 添加 / 2 撤销");
    Checks.require(op.equals("1") || op.equals("2"), "INVALID_INPUT", "请选择 1 或 2。");
    return op.equals("1");
  }

  private static boolean enabled(CliContext c) {
    String op = c.view.ask("1 启用 / 2 停用");
    Checks.require(op.equals("1") || op.equals("2"), "INVALID_INPUT", "请选择 1 或 2。");
    return op.equals("1");
  }

  public static void showPreview(CliContext c, PermissionPreview p) {
    c.view.page();
    c.view.title("授权变更预演 / " + p.id());
    c.view.line("基于策略 v" + p.revision() + " · 角色 " + p.roleId() + " · 五分钟内有效");
    Set<Grant> before = new HashSet<>(p.before()), after = new HashSet<>(p.after());
    before.stream()
        .filter(g -> !after.contains(g))
        .forEach(g -> c.view.line(c.view.style.gold("撤销 · " + g.description())));
    after.stream()
        .filter(g -> !before.contains(g))
        .forEach(g -> c.view.line(c.view.style.good("新增 · " + g.description())));
    c.view.line(
        "当前对象判定变化 " + p.changedDecisions() + " 项 · 影响用户 " + p.affectedUsers().size() + " 人");
    c.view.line("涉及用户：" + String.join("、", new TreeSet<>(p.affectedUsers())));
    c.view.line(c.view.style.dim("基线为各账号全部已分配角色激活；以下仅展示前 10 项变化。"));
    p.samples().stream().limit(10).forEach(c.view::line);
    c.view.line(c.view.style.dim("策略尚未修改；预演审计已记录。通过“提交预演”入口生效。"));
  }

  public static void matrix(CliContext c, PolicyState p) {
    c.view.title("用户 / 分配角色");
    c.view.compactTable(
        new String[] {"用户 ID", "账号", "姓名", "直接角色"},
        new int[] {12, 12, 14, 28},
        p.users().values().stream()
            .sorted(Comparator.comparing(User::id))
            .map(
                u ->
                    new String[] {
                      u.id(),
                      u.username(),
                      u.name(),
                      String.join(
                          ",", new TreeSet<>(p.assignments().getOrDefault(u.id(), Set.of())))
                    })
            .toList());
    c.view.ask("回车查看权限矩阵");
    PolicyMatrixView.show(c.view, p);
  }
}

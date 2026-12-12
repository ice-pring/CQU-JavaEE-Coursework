package labgate.cli;

import java.util.*;
import labgate.auth.PolicyState;
import labgate.domain.*;

/** 按角色横向展示权限矩阵，通过分页和缩略标签适配终端列宽。 */
public final class PolicyMatrixView {
  private PolicyMatrixView() {}

  public static void show(ConsoleView view, PolicyState policy) {
    List<Role> roles =
        policy.roles().values().stream().sorted(Comparator.comparing(Role::id)).toList();
    int page = 0;
    int permissionPage = 0;
    int permissionPageSize = Math.max(5, Math.min(20, view.height - 14));
    int perPage = view.width >= 90 ? 4 : view.width >= 75 ? 3 : 2;
    while (true) {
      List<Role> selected =
          roles.subList(page * perPage, Math.min(page * perPage + perPage, roles.size()));
      String[] headers = new String[selected.size() + 1];
      int[] widths = new int[headers.length];
      headers[0] = "权限 / 角色";
      widths[0] = 24;
      for (int i = 0; i < selected.size(); i++) {
        headers[i + 1] = selected.get(i).id();
        widths[i + 1] = 13;
      }
      List<String[]> rows = new ArrayList<>();
      for (Permission permission :
          policy.permissions().values().stream()
              .sorted(Comparator.comparing(Permission::code))
              .toList()) {
        String[] row = new String[headers.length];
        row[0] = permission.code();
        for (int i = 0; i < selected.size(); i++)
          row[i + 1] = scope(policy, selected.get(i), permission.code());
        rows.add(row);
      }
      permissionPage =
          Math.min(permissionPage, Math.max(0, (rows.size() - 1) / permissionPageSize));
      int from = permissionPage * permissionPageSize,
          to = Math.min(from + permissionPageSize, rows.size());
      view.page();
      view.title("权限矩阵 / 策略 v" + policy.version());
      view.compactTable(headers, widths, rows.subList(from, to));
      for (Role r : selected)
        view.line(view.style.dim(r.id() + "  " + r.name() + (r.enabled() ? "" : "（停用）")));
      view.line(view.style.dim("* 含继承授权；空白点表示无授权。设备范围的数量仅作显示缩略。"));
      view.line(
          "权限页 "
              + (permissionPage + 1)
              + " / "
              + Math.max(1, (rows.size() + permissionPageSize - 1) / permissionPageSize)
              + " · j 下一页 · k 上一页");
      view.line("n 下一组角色 / p 上一组 / 0 返回");
      String op = view.ask("操作");
      if (op.equals("0") || op.isEmpty()) return;
      if (op.equals("n") && (page + 1) * perPage < roles.size()) page++;
      else if (op.equals("p") && page > 0) page--;
      else if (op.equals("j") && to < rows.size()) permissionPage++;
      else if (op.equals("k") && permissionPage > 0) permissionPage--;
      else view.error("没有对应的角色页。");
    }
  }

  private static String scope(PolicyState p, Role role, String permission) {
    Set<String> closure = p.roleClosure(role.id());
    List<Grant> grants =
        p.grants().stream()
            .filter(g -> closure.contains(g.roleId()) && g.permission().equals(permission))
            .toList();
    if (grants.isEmpty()) return "·";
    boolean inherited = grants.stream().anyMatch(g -> !g.roleId().equals(role.id()));
    Set<Scope> scopes = new HashSet<>();
    grants.forEach(g -> scopes.add(g.scope()));
    String text;
    if (scopes.contains(Scope.ALL)) text = "全部";
    else {
      List<String> parts = new ArrayList<>();
      if (scopes.contains(Scope.OWN)) parts.add("本人");
      if (scopes.contains(Scope.LAB)) parts.add("实验室");
      if (scopes.contains(Scope.ASSET))
        parts.add(
            "设备×"
                + grants.stream()
                    .filter(g -> g.scope() == Scope.ASSET)
                    .map(Grant::assetId)
                    .distinct()
                    .count());
      text = String.join("+", parts);
    }
    return text + (inherited ? "*" : "");
  }
}

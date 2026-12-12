package labgate.cli;

import java.util.*;
import labgate.auth.Decision;
import labgate.service.AuthorizationComparison;

/** 并排展示同一快照下的授权结果，完整依据支持分行分页。 */
public final class AuthorizationComparisonView {
  private AuthorizationComparisonView() {}

  public static void show(ConsoleView v, AuthorizationComparison comparison) {
    int width = (v.width - 8) / 2;
    List<String[]> lines = new ArrayList<>();
    List<String> left = comparison.leftDecision().trace(),
        right = comparison.rightDecision().trace();
    for (int i = 0; i < 6; i++) {
      List<String> a =
          DisplayWidth.wrap((i + 1) + ". " + (i < left.size() ? left.get(i) : "未执行（此前已拒绝）"), width);
      List<String> b =
          DisplayWidth.wrap(
              (i + 1) + ". " + (i < right.size() ? right.get(i) : "未执行（此前已拒绝）"), width);
      for (int j = 0; j < Math.max(a.size(), b.size()); j++)
        lines.add(new String[] {j < a.size() ? a.get(j) : "", j < b.size() ? b.get(j) : ""});
    }
    int page = 0, size = Math.max(4, v.height - 15);
    while (true) {
      v.page();
      v.title("授权对照 / 同一策略 v" + comparison.revision());
      v.paragraph(comparison.permission() + " · " + comparison.target().id());
      v.line(v.style.dim("基线：当前分配角色全部激活；非用户实际会话。"));
      v.line(
          DisplayWidth.fit(comparison.left().name() + " / " + comparison.left().id(), width)
              + "  │  "
              + DisplayWidth.fit(
                  comparison.right().name() + " / " + comparison.right().id(), width));
      v.line(
          verdict(v, comparison.leftDecision(), width)
              + "  │  "
              + verdict(v, comparison.rightDecision(), width));
      v.line(v.style.dim("─".repeat(width * 2 + 5)));
      int from = page * size, to = Math.min(lines.size(), from + size);
      for (String[] line : lines.subList(from, to))
        v.line(DisplayWidth.fit(line[0], width) + "  │  " + DisplayWidth.fit(line[1], width));
      v.line(v.style.dim("只计算授权判定，不执行借用/审批；业务状态仍须校验。"));
      String op =
          v.ask(
              "依据页 "
                  + (page + 1)
                  + "/"
                  + ((lines.size() + size - 1) / size)
                  + " · j 下一页 / k 上一页 / 0 返回");
      if (op.equals("0") || op.isEmpty()) return;
      if (op.equals("j") && to < lines.size()) page++;
      else if (op.equals("k") && page > 0) page--;
    }
  }

  private static String verdict(ConsoleView v, Decision d, int width) {
    String text = DisplayWidth.fit((d.allowed() ? "允许" : "拒绝") + " · " + d.code(), width);
    return d.allowed() ? v.style.good(text) : v.style.bad(text);
  }
}

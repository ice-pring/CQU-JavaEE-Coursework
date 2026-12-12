package campusloop.jobs;

import campusloop.application.Passwords;
import campusloop.authorization.*;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

// 范围指纹忽略名称和冗余ALL授权，保留影响实际读取谓词的角色结果。
public record JobScope(String hash, String label, long revision, PolicyState policy) {
  public static JobScope current(Connection c, AccessSubject subject, ReportKind kind)
      throws SQLException {
    return current(PolicyState.actor(c, subject.userId()), subject, kind);
  }

  public static JobScope current(PolicyState state, AccessSubject subject, ReportKind kind) {
    AccessControl.require(state, subject, Permission.REPORT_EXPORT, AccessTarget.system());
    AccessControl.require(
        state,
        subject,
        Permission.REPORT_MANAGE,
        AccessTarget.user(state.users().get(subject.userId())));
    AccessControl.require(state, subject, kind.readPermission(), AccessTarget.entryPoint());
    var grants = state.matching(subject, kind.readPermission());
    Set<String> parts = new TreeSet<>();
    List<String> labels = new ArrayList<>();
    if (grants.stream().anyMatch(g -> "ALL".equals(g.scope()))) {
      parts.add("ALL");
      labels.add("全部授权目标");
    } else {
      if (grants.stream().anyMatch(g -> "OWN".equals(g.scope()))) {
        parts.add("OWN");
        labels.add("本人相关");
      }
      if (grants.stream().anyMatch(g -> "CAMPUS".equals(g.scope()))) {
        var campuses =
            state.campuses().getOrDefault(subject.userId(), Set.of()).stream().sorted().toList();
        for (String campus : campuses) parts.add("CAMPUS:" + campus);
        labels.add("管理校区：" + (campuses.isEmpty() ? "尚未分配" : String.join("、", campuses)));
      }
      var items =
          grants.stream()
              .filter(g -> "ITEM".equals(g.scope()))
              .map(Grant::reference)
              .distinct()
              .sorted()
              .toList();
      for (String item : items) parts.add("ITEM:" + item);
      if (!items.isEmpty()) labels.add("指定商品：" + String.join("、", items));
    }
    String label = String.join("；", labels);
    if (label.length() > 500) label = label.substring(0, 497) + "...";
    return new JobScope(
        Passwords.digest(subject.userId() + "\n" + kind + "\n" + String.join("\n", parts)),
        label,
        state.revision(),
        state);
  }
}

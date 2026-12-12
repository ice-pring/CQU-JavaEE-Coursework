package labgate.service;

import java.util.*;
import labgate.auth.PolicyState;
import labgate.domain.*;

/** 以稳定顺序组织完整授权证据，供审计追溯和变更前后比较。 */
public final class PolicyEvidence {
  private PolicyEvidence() {}

  public static String render(PolicyState p) {
    StringBuilder b = new StringBuilder("策略 v" + p.version() + "\n");
    p.users().values().stream()
        .sorted(Comparator.comparing(User::id))
        .forEach(u -> b.append("用户 ").append(u).append('\n'));
    p.roles().values().stream()
        .sorted(Comparator.comparing(Role::id))
        .forEach(r -> b.append("角色 ").append(r).append('\n'));
    p.permissions().values().stream()
        .sorted(Comparator.comparing(Permission::code))
        .forEach(x -> b.append("权限 ").append(x).append('\n'));
    p.grants().stream()
        .sorted(Comparator.comparing(Grant::roleId).thenComparing(Grant::description))
        .forEach(
            g ->
                b.append("授权 ")
                    .append(g.roleId())
                    .append(" → ")
                    .append(g.description())
                    .append('\n'));
    renderMap(b, "分配", p.assignments());
    renderMap(b, "继承", p.children());
    renderMap(b, "负责实验室", p.managedLabs());
    p.conflicts().stream()
        .map(x -> String.join(" <> ", new TreeSet<>(x)))
        .sorted()
        .forEach(x -> b.append("互斥 ").append(x).append('\n'));
    return b.toString();
  }

  private static void renderMap(StringBuilder b, String label, Map<String, Set<String>> values) {
    new TreeMap<>(values)
        .forEach(
            (key, set) ->
                b.append(label)
                    .append(' ')
                    .append(key)
                    .append(" → ")
                    .append(new TreeSet<>(set))
                    .append('\n'));
  }
}

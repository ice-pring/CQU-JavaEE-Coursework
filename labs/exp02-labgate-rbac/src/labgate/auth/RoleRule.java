package labgate.auth;

public final class RoleRule extends AccessRule {
  protected boolean check(RuleContext c) {
    var ids = c.policy.effectiveRoles(c.session);
    if (ids.isEmpty()) return c.reject("NO_ACTIVE_ROLE", "当前会话没有有效的激活角色");
    for (var pair : c.policy.conflicts())
      if (ids.containsAll(pair)) return c.reject("ROLE_CONFLICT", "当前激活角色违反互斥约束");
    c.passed("有效角色：" + ids.stream().sorted().map(id -> c.policy.roles().get(id).name()).toList());
    return true;
  }
}

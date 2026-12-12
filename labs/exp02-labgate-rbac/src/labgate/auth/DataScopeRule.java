package labgate.auth;

public final class DataScopeRule extends AccessRule {
  protected boolean check(RuleContext c) {
    if (c.target.collection()) {
      c.passed("集合入口；结果仍逐条按资源范围过滤");
      return true;
    }
    var hit =
        c.policy.matching(c.session, c.permission).stream()
            .filter(g -> ScopePolicies.accepts(c.policy, c.session, g, c.target))
            .toList();
    if (hit.isEmpty()) return c.reject("OUT_OF_SCOPE", "目标不在当前权限的数据或设备授权范围内");
    c.passed(
        "范围依据："
            + hit.stream()
                .map(g -> c.policy.roles().get(g.roleId()).name() + " → " + g.description())
                .toList());
    return true;
  }
}

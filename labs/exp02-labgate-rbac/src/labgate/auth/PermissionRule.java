package labgate.auth;

public final class PermissionRule extends AccessRule {
  protected boolean check(RuleContext c) {
    if (!c.policy.permissions().containsKey(c.permission)
        || c.policy.matching(c.session, c.permission).isEmpty())
      return c.reject("MISSING_PERMISSION", "缺少权限 " + c.permission);
    c.passed("命中权限：" + c.permission);
    return true;
  }
}

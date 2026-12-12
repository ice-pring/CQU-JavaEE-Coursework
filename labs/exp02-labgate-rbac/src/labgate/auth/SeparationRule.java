package labgate.auth;

public final class SeparationRule extends AccessRule {
  protected boolean check(RuleContext c) {
    if (c.permission.equals("loan:approve") && c.session.userId().equals(c.target.ownerId()))
      return c.reject("SELF_APPROVAL", "不能审批本人提交的借用申请");
    c.passed("操作职责分离约束满足");
    return true;
  }
}

package labgate.auth;

/** 操作和对象类型匹配，避免把“审批申请”错误解释成“审批设备目录”。 */
public final class TargetKindRule extends AccessRule {
  protected boolean check(RuleContext c) {
    if (c.target.collection()) {
      c.passed("集合入口能力检查");
      return true;
    }
    String expected = c.policy.permissions().get(c.permission).targetKind();
    if (!expected.equals(c.target.kind()))
      return c.reject("WRONG_TARGET_KIND", "此权限需要 " + expected + " 类型的目标。");
    c.passed("目标类型匹配：" + expected);
    return true;
  }
}

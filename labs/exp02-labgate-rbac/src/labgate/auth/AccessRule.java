package labgate.auth;

/** 责任链模式：遇到首条拒绝即结束检查，轨迹记录实际经过的规则。 */
public abstract class AccessRule {
  private AccessRule next;

  public final AccessRule then(AccessRule rule) {
    next = rule;
    return rule;
  }

  public final boolean evaluate(RuleContext context) {
    return check(context) && (next == null || next.evaluate(context));
  }

  protected abstract boolean check(RuleContext context);
}

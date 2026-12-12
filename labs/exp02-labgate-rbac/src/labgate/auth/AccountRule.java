package labgate.auth;

import labgate.domain.User;

public final class AccountRule extends AccessRule {
  protected boolean check(RuleContext c) {
    User u = c.session == null ? null : c.policy.users().get(c.session.userId());
    if (u == null || !u.enabled()) return c.reject("ACCOUNT_DISABLED", "账号不存在或已停用");
    c.passed("账号有效：" + u.name());
    return true;
  }
}

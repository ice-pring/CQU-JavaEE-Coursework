package labgate.auth;

import labgate.domain.*;

/** 无数据库副作用的规则计算器，也用于预演和逐条数据过滤。 */
public final class AuthorizationEngine {
  private final AccessRule first = new AccountRule();

  public AuthorizationEngine() {
    first
        .then(new RoleRule())
        .then(new PermissionRule())
        .then(new TargetKindRule())
        .then(new DataScopeRule())
        .then(new SeparationRule());
  }

  public Decision decide(PolicyState p, Session s, String permission, Target target) {
    RuleContext c = new RuleContext(p, s, permission, target);
    boolean yes = first.evaluate(c);
    return new Decision(yes, c.code, c.reason, p.version(), c.trace);
  }
}

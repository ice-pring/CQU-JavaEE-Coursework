package labgate.service;

import java.sql.*;
import labgate.auth.*;
import labgate.core.AppException;
import labgate.db.SqlWork;
import labgate.domain.*;

/** 代理模式：先在当前事务中核对操作能力和实际对象，再调用业务动作。 */
public final class AuthorizedActionProxy<T> implements TransactionalAction<T> {
  private final AuthorizationEngine engine;
  private final Session actor;
  private final String permission;
  private final SqlWork<Target> target;
  private final TransactionalAction<T> delegate;
  private Decision lastDecision;

  public String evidence() {
    return lastDecision == null
        ? "授权规则尚未执行"
        : "鉴权时策略 v" + lastDecision.policyVersion() + "\n" + String.join("\n", lastDecision.trace());
  }

  public AuthorizedActionProxy(
      AuthorizationEngine e,
      Session s,
      String p,
      SqlWork<Target> target,
      TransactionalAction<T> delegate) {
    engine = e;
    actor = s;
    permission = p;
    this.target = target;
    this.delegate = delegate;
  }

  public T run(Connection c) throws SQLException {
    PolicyState policy = PolicyState.load(c);
    Decision capability = engine.decide(policy, actor, permission, Target.catalog("ENTRY"));
    lastDecision = capability;
    if (!capability.allowed()) throw new AppException(capability.code(), capability.reason());
    Decision decision = engine.decide(policy, actor, permission, target.run(c));
    lastDecision = decision;
    if (!decision.allowed()) throw new AppException(decision.code(), decision.reason());
    return delegate.run(c);
  }
}

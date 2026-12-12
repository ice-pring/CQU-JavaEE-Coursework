package campusloop.authorization;

import campusloop.persistence.Database;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;

// 代理与业务动作共用连接及门控：最新授权、业务变更、成功审计一起提交。
public final class AuthorizedActionProxy<T> implements Database.Work<T> {
  private final AccessSubject subject;
  private final Permission permission;
  private final AccessTarget target;
  private final Database.Work<T> delegate;
  private final Clock clock;

  public AuthorizedActionProxy(
      AccessSubject subject,
      Permission permission,
      AccessTarget target,
      Database.Work<T> delegate,
      Clock clock) {
    this.subject = subject;
    this.permission = permission;
    this.target = target;
    this.delegate = delegate;
    this.clock = clock;
  }

  @Override
  // 在同一个连接上先授权后执行业务，再记录成功的操作事实。
  public T run(Connection connection) throws SQLException {
    var decision = AccessControl.require(connection, subject, permission, target);
    // 业务动作与成功审计使用同一连接；审计写入失败时由外层事务统一回滚。
    T result = delegate.run(connection);
    AccessTarget auditTarget = target;
    if (target.id() == 0 && !"SYSTEM".equals(target.kind()) && result instanceof Long id)
      auditTarget =
          new AccessTarget(
              target.kind(),
              id,
              target.owner(),
              target.otherParty(),
              target.campus(),
              "LISTING".equals(target.kind()) ? id : target.itemId(),
              false);
    AuditStore.write(
        connection,
        subject,
        permission.code(),
        auditTarget,
        "SUCCESS",
        decision.revision(),
        permission.getLabel() + "已受理",
        String.join("\n", decision.trace()),
        clock);
    return result;
  }
}

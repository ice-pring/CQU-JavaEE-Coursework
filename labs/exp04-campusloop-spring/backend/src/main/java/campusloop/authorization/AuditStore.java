package campusloop.authorization;

import campusloop.persistence.Sql;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;

// 权威审计在调用方事务内写入；证据仅包含授权与业务摘要。
public final class AuditStore {
  private AuditStore() {}

  // 自动到期由应用维护器执行，显式保留系统身份而非归到某位用户。
  public static long system(
      Connection c,
      String action,
      AccessTarget target,
      String summary,
      String evidence,
      Clock clock)
      throws SQLException {
    long revision;
    try (var statement = Sql.prepare(c, "SELECT revision FROM auth_policy WHERE singleton=1");
        var rows = statement.executeQuery()) {
      rows.next();
      revision = rows.getLong(1);
    }
    return Sql.insert(
        c,
        "INSERT INTO"
            + " auth_audit(actor_id,action,target_kind,target_id,campus,item_id,result,policy_revision,request_id,summary,evidence,created_at)"
            + " VALUES(NULL,?,?,?,?,?,'SUCCESS',?,'maintenance',?,?,?)",
        action,
        target.kind(),
        target.id(),
        target.campus(),
        target.itemId(),
        revision,
        summary,
        evidence,
        LocalDateTime.now(clock));
  }

  public static long write(
      Connection c,
      AccessSubject subject,
      String action,
      AccessTarget target,
      String result,
      long revision,
      String summary,
      String evidence,
      Clock clock)
      throws SQLException {
    return Sql.insert(
        c,
        "INSERT INTO"
            + " auth_audit(actor_id,action,target_kind,target_id,campus,item_id,result,policy_revision,request_id,summary,evidence,created_at)"
            + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
        subject.userId(),
        action,
        target.kind(),
        target.id(),
        target.campus(),
        target.itemId(),
        result,
        revision,
        subject.requestId(),
        summary,
        evidence,
        LocalDateTime.now(clock));
  }
}

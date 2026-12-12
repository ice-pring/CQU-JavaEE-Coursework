package labgate.jobs;

import java.nio.file.Path;
import java.sql.*;
import java.time.Clock;
import labgate.auth.*;
import labgate.core.*;
import labgate.db.*;
import labgate.domain.*;
import labgate.events.*;
import labgate.service.Audit;

public record TaskContext(
    String id,
    Session actor,
    long policyVersion,
    String permission,
    Database db,
    AuthorizationEngine engine,
    Audit audit,
    Clock clock,
    EventBus events,
    Path exports,
    CancellationToken cancel,
    JobHooks hooks) {
  public void verify(Connection c) throws SQLException {
    // 与取消提交、最终发布共用策略事务锁，避免提交后再设置内存标志的竞争窗口。
    Checks.require(
        !cancel.requested()
            && Sql.number(
                    c,
                    "SELECT COUNT(*) FROM background_job WHERE id=? AND cancel_requested=TRUE",
                    id)
                == 0,
        "TASK_CANCELLED",
        "任务已在安全检查点取消。");
    Checks.require(
        Database.version(c) == policyVersion, "TASK_POLICY_CHANGED", "授权版本已变化；本次结果不发布，请重新提交任务。");
    Decision d = engine.decide(PolicyState.load(c), actor, permission, Target.catalog("TASK"));
    Checks.require(d.allowed(), d.code(), d.reason());
  }

  public void checkpoint(long processed, long total, String detail) {
    db.tx(
        c -> {
          verify(c);
          Sql.update(
              c,
              "UPDATE background_job SET processed=?,total=?,detail=?,updated=? WHERE id=? AND"
                  + " status IN('QUEUED','RUNNING')",
              processed,
              total,
              detail,
              clock.instant().toString(),
              id);
          return null;
        });
  }
}

package campusloop.reliability;

import campusloop.authorization.AccessControl;
import campusloop.authorization.AccessSubject;
import campusloop.authorization.AccessTarget;
import campusloop.authorization.AuditStore;
import campusloop.authorization.Permission;
import campusloop.persistence.Database;
import campusloop.persistence.Sql;
import java.time.Clock;
import java.time.LocalDateTime;

// 检查结果对应同一读取快照，保留运行身份、时间和每条实际判定。
public final class ConsistencyService {
  private final Database database;
  private final Clock clock;
  private final ConsistencyChecks checks;

  public ConsistencyService(Database database, Clock clock) {
    this(database, clock, null);
  }

  public ConsistencyService(Database database, Clock clock, campusloop.jobs.ExportFiles files) {
    this.database = database;
    this.clock = clock;
    this.checks = new ConsistencyChecks(files);
  }

  public long run(AccessSubject subject) {
    return database.snapshot(
        c -> {
          var authorization =
              AccessControl.require(c, subject, Permission.SYSTEM_READ, AccessTarget.system());
          LocalDateTime now = LocalDateTime.now(clock);
          var findings = checks.inspect(c, now);
          long errors = findings.stream().filter(f -> "ERROR".equals(f.severity())).count();
          long warnings = findings.stream().filter(f -> "WARNING".equals(f.severity())).count();
          long id =
              Sql.insert(
                  c,
                  "INSERT INTO"
                      + " consistency_run(actor_id,created_at,total_checks,error_checks,warning_checks)"
                      + " VALUES(?,?,?,?,?)",
                  subject.userId(),
                  now,
                  findings.size(),
                  errors,
                  warnings);
          for (var finding : findings)
            Sql.update(
                c,
                "INSERT INTO consistency_result VALUES(?,?,?,?,?,?,?,?)",
                id,
                finding.code(),
                finding.group(),
                finding.label(),
                finding.severity(),
                finding.affected(),
                finding.explanation(),
                finding.samples());
          AuditStore.write(
              c,
              subject,
              "system:check",
              AccessTarget.system(),
              "SUCCESS",
              authorization.revision(),
              "已完成一致性检查 #" + id,
              "检查项=" + findings.size() + "；异常项=" + errors + "；待维护项=" + warnings,
              clock);
          return id;
        });
  }
}

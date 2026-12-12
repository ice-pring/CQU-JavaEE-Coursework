package campusloop.jobs;

import campusloop.application.BusinessException;
import campusloop.authorization.*;
import campusloop.persistence.Sql;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.HashSet;

// 任务行与固定角色共同装载，行锁串行化取消、准备和发布。
public final class JobStore {
  private JobStore() {}

  public static ExportJob load(Connection c, long id, boolean lock) throws SQLException {
    try (var statement =
            Sql.prepare(
                c, "SELECT * FROM background_job WHERE id=?" + (lock ? " FOR UPDATE" : ""), id);
        var r = statement.executeQuery()) {
      if (!r.next()) throw new BusinessException(404, "这份导出任务暂时找不到了。");
      var roles = new HashSet<String>();
      try (var roleQuery =
              Sql.prepare(
                  c, "SELECT role_code FROM job_actor_role WHERE job_id=? ORDER BY role_code", id);
          var roleRows = roleQuery.executeQuery()) {
        while (roleRows.next()) roles.add(roleRows.getString(1));
      }
      return new ExportJob(
          id,
          new JobActor(r.getLong("actor_id"), roles, r.getString("request_id")),
          new ExportRequest(
              ReportKind.parse(r.getString("kind")),
              r.getString("side_filter"),
              r.getString("state_filter"),
              r.getString("result_filter"),
              r.getString("keyword")),
          r.getLong("policy_revision"),
          r.getString("scope_hash"),
          r.getString("scope_label"),
          r.getString("file_token"),
          JobStatus.valueOf(r.getString("status")),
          r.getBoolean("cancel_requested"),
          r.getObject("created_at", LocalDateTime.class),
          r.getObject("started_at", LocalDateTime.class),
          r.getObject("finished_at", LocalDateTime.class),
          r.getObject("source_time", LocalDateTime.class),
          r.getInt("rows_done"),
          r.getInt("total_rows"),
          r.getLong("byte_size"),
          r.getString("sha256"),
          r.getObject("published_revision", Long.class),
          r.getString("message"));
    }
  }

  public static void manage(Connection c, AccessSubject subject) throws SQLException {
    var state = PolicyState.actor(c, subject.userId());
    AccessControl.require(
        state,
        subject,
        Permission.REPORT_MANAGE,
        AccessTarget.user(state.users().get(subject.userId())));
  }

  public static ExportJob owned(Connection c, long id, AccessSubject subject, boolean lock)
      throws SQLException {
    manage(c, subject);
    var job = load(c, id, lock);
    if (job.actor().userId() != subject.userId()) throw new BusinessException(404, "这份导出任务暂时找不到了。");
    return job;
  }

  public static void release(Connection c, long id) throws SQLException {
    Sql.update(c, "UPDATE job_slot SET job_id=NULL WHERE job_id=?", id);
  }
}

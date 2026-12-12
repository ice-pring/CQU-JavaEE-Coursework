package campusloop.jobs;

import campusloop.authorization.*;
import campusloop.persistence.ReadSelection;
import campusloop.persistence.Sql;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

// 审计摘要采用审计列表的相同范围，完整长证据继续保留在受控详情中。
public final class AuditExportTask extends ExportTask {
  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

  public AuditExportTask(JobService service, ExportJob job) {
    super(service, job);
  }

  @Override
  // 审计导出应用请求时的筛选与当前任务授权范围，保持列定义稳定。
  protected ExportDataset select(Connection c) throws SQLException {
    var scope =
        AccessControl.scope(
            c,
            job.actor().subject(),
            Permission.AUDIT,
            new ScopePolicies.Columns("a.actor_id", null, "a.campus", "a.item_id"));
    var selected =
        ReadSelection.audit(scope, job.request().keyword(), job.request().result(), null);
    try (var statement =
            Sql.prepare(
                c,
                "SELECT COUNT(*) FROM auth_audit a" + selected.where(),
                selected.arguments().toArray());
        var rows = statement.executeQuery()) {
      rows.next();
      bounded(rows.getLong(1));
    }
    List<List<String>> values = new ArrayList<>();
    try (var statement =
            Sql.prepare(
                c,
                "SELECT a.*,COALESCE(u.display_name,'系统维护') actor_name FROM auth_audit a LEFT JOIN"
                    + " app_user u ON u.id=a.actor_id"
                    + selected.where()
                    + " ORDER BY a.id",
                selected.arguments().toArray());
        var rows = statement.executeQuery()) {
      while (rows.next())
        values.add(
            List.of(
                Long.toString(rows.getLong("id")),
                rows.getString("actor_name"),
                rows.getString("action"),
                rows.getString("target_kind") + " #" + rows.getLong("target_id"),
                rows.getString("result"),
                "v" + rows.getLong("policy_revision"),
                rows.getString("request_id"),
                rows.getString("summary"),
                rows.getObject("created_at", LocalDateTime.class).format(TIME)));
    }
    return new ExportDataset(
        List.of("审计编号", "操作者", "动作", "目标", "执行结果", "策略版本", "请求关联", "处理摘要", "发生时间"),
        values,
        LocalDateTime.now(service.clock()));
  }
}

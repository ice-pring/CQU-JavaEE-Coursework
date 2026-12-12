package labgate.jobs;

import java.sql.*;
import java.util.List;
import labgate.core.AppException;
import labgate.db.*;

public final class JobRepository {
  private JobRepository() {}

  private static JobView map(ResultSet r) throws SQLException {
    return new JobView(
        r.getString("id"),
        r.getString("owner_id"),
        r.getString("kind"),
        r.getString("status"),
        r.getLong("processed"),
        r.getLong("total"),
        r.getString("detail"),
        r.getString("result_path"),
        r.getString("created"),
        r.getLong("policy_revision"),
        r.getString("role_roots"));
  }

  public static List<JobView> all(Connection c) throws SQLException {
    return Sql.list(c, "SELECT * FROM background_job ORDER BY created,id", JobRepository::map);
  }

  public static JobView one(Connection c, String id) throws SQLException {
    return Sql.list(c, "SELECT * FROM background_job WHERE id=?", JobRepository::map, id).stream()
        .findFirst()
        .orElseThrow(() -> new AppException("NOT_FOUND", "任务不存在。"));
  }
}

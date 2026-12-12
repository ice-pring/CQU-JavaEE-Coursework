package labgate.jobs;

import java.sql.*;
import labgate.core.AppException;
import labgate.db.Sql;

/** 发布时与任务成功状态同事务保存；身份和角色上下文取自持久化任务。 */
public record ExportReceipt(
    String jobId, long dataRows, long bytes, String sha256, String generated) {
  public static ExportReceipt load(Connection c, String id) throws SQLException {
    return Sql.list(
            c,
            "SELECT * FROM export_receipt WHERE job_id=?",
            r ->
                new ExportReceipt(
                    r.getString("job_id"),
                    r.getLong("data_rows"),
                    r.getLong("byte_count"),
                    r.getString("sha256"),
                    r.getString("generated")),
            id)
        .stream()
        .findFirst()
        .orElseThrow(() -> new AppException("RESULT_RECEIPT_MISSING", "此报告缺少生成凭据，请重新生成。"));
  }
}

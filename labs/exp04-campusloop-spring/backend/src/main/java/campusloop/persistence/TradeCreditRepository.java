package campusloop.persistence;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;

public final class TradeCreditRepository {
  public record Evidence(long completed, long partners, long reviews, long reviewers, double score,
      long conditionReports, long conditionMatches, long conditionPeers, long appointments, long punctual, long pickupPeers,
      long personalCancellations, long otherCancellations) {}

  public record History(Evidence seller, Evidence buyer) {}

  private final Database database;

  public TradeCreditRepository(Database database) { this.database = database; }

  // 一次读取获取买卖两侧的统计，避免标签在并发写入时使用不同快照。
  public History history(long member, LocalDateTime since, LocalDateTime now) {
    // 成交、评价和取消记录在同一个数据库快照内读取，避免两侧看到不同提交版本。
    return database.snapshot(c -> new History(
        evidence(c, member, since, now, true), evidence(c, member, since, now, false)));
  }

  private static Evidence evidence(Connection c, long member, LocalDateTime since, LocalDateTime now,
      boolean selling) throws SQLException {
    String side = selling ? "o.seller_id" : "o.buyer_id";
    String partner = selling ? "o.buyer_id" : "o.seller_id";
    String rating = selling ? "f.rating" : "b.rating";
    // 成色只由买家评价本单商品；买家侧的信用统计只读卖家给出的评分。
    String condition = selling ? "f.condition_matched" : "CAST(NULL AS BOOLEAN)";
    // 各关联表每笔订单至多一行，聚合后公开计数，不返回对手方、地点或取消明细。
    // 准时列的 NULL 表示缺少可核验的自提证据，FALSE 才表示核码超出预约时窗。
    // 取消归因比较发起人和当前角色的订单参与人，双方协商及旧记录进入其余取消。
    String sql = """
        SELECT COUNT(CASE WHEN completed THEN 1 END),
          COUNT(DISTINCT CASE WHEN completed THEN partner END), COUNT(rating),
          COUNT(DISTINCT CASE WHEN rating IS NOT NULL THEN partner END), COALESCE(AVG(CAST(rating AS DOUBLE)),0),
          COUNT(condition_matched), COUNT(CASE WHEN condition_matched THEN 1 END),
          COUNT(DISTINCT CASE WHEN condition_matched IS NOT NULL THEN partner END),
          COUNT(punctual), COUNT(CASE WHEN punctual THEN 1 END),
          COUNT(DISTINCT CASE WHEN punctual IS NOT NULL THEN partner END),
          COUNT(CASE WHEN personal_cancel THEN 1 END),
          COUNT(CASE WHEN cancelled AND NOT personal_cancel THEN 1 END)
        FROM (
          SELECT o.status='COMPLETED' AS completed, %s AS partner, %s AS rating, %s AS condition_matched,
            CASE WHEN o.status='COMPLETED' AND o.delivery_method='PICKUP' AND m.confirmed=TRUE
              THEN o.pickup_handed_at BETWEEN DATEADD('MINUTE',-15,m.starts_at) AND DATEADD('MINUTE',15,m.starts_at)
              END AS punctual,
            o.status='CANCELLED' AS cancelled,
            o.status='CANCELLED' AND COALESCE(o.cancelled_by=%s AND o.cancellation_reason='PERSONAL_CHANGE',FALSE)
              AS personal_cancel
          FROM trade_order o LEFT JOIN order_meeting m ON m.order_id=o.id
            LEFT JOIN trade_feedback f ON f.order_id=o.id AND o.status='COMPLETED' AND f.visible=TRUE
            LEFT JOIN trade_buyer_feedback b ON b.order_id=o.id AND o.status='COMPLETED'
          WHERE %s=? AND o.status IN ('COMPLETED','CANCELLED') AND o.updated_at BETWEEN ? AND ?
        ) evidence
        """.formatted(partner, rating, condition, side, side);
    try (var query = Sql.prepare(c, sql, member, since, now); var row = query.executeQuery()) {
      row.next();
      return new Evidence(row.getLong(1), row.getLong(2), row.getLong(3), row.getLong(4), row.getDouble(5),
          row.getLong(6), row.getLong(7), row.getLong(8), row.getLong(9), row.getLong(10), row.getLong(11),
          row.getLong(12), row.getLong(13));
    }
  }
}

package campusloop.persistence;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// 口碑仅统计可见的真实成交评价；订单详情的评价资格由订单参与关系限定。
public final class FeedbackRepository {
  private final Database database;

  public FeedbackRepository(Database database) {
    this.database = database;
  }

  public Map<String, Object> forOrder(long order, long actor) {
    return database.read(
        connection -> {
          OrderRepository.requireParticipant(OrderRepository.get(connection, order, false), actor);
          try (var statement =
                  Sql.prepare(
                      connection,
                      "SELECT f.*,u.display_name FROM trade_feedback f JOIN app_user u ON"
                          + " f.buyer_id=u.id WHERE f.order_id=?",
                      order);
              var rows = statement.executeQuery()) {
            return rows.next() ? view(rows) : Map.of();
          }
        });
  }

  public Map<String, Object> forOrder(long order, campusloop.authorization.AccessSubject subject) {
    return database.snapshot(
        c -> {
          OrderRepository.authorized(c, order, subject);
          try (var statement =
                  Sql.prepare(
                      c,
                      "SELECT f.*,u.display_name FROM trade_feedback f JOIN app_user u ON"
                          + " f.buyer_id=u.id WHERE f.order_id=?",
                      order);
              var rows = statement.executeQuery()) {
            return rows.next() ? view(rows) : Map.of();
          }
        });
  }

  public Map<String, Object> seller(long seller, int page) {
    MemberRepository.page(page);
    return database.snapshot(
        connection -> {
          Map<String, Object> summary = summary(connection, seller);
          long total = (long) summary.get("count"), pages = Math.max(1, (total + 9) / 10);
          int currentPage = (int) Math.min(page, pages);
          List<Map<String, Object>> feedback = new ArrayList<>();
          try (var statement =
                  Sql.prepare(
                      connection,
                      "SELECT f.*,u.display_name,o.snapshot_title FROM trade_feedback f JOIN"
                          + " app_user u ON f.buyer_id=u.id JOIN trade_order o ON f.order_id=o.id"
                          + " WHERE f.seller_id=? AND f.visible=TRUE ORDER BY f.created_at"
                          + " DESC,f.id DESC LIMIT ? OFFSET ?",
                      seller,
                      10,
                      (currentPage - 1) * 10);
              var rows = statement.executeQuery()) {
            while (rows.next()) {
              var entry = new java.util.LinkedHashMap<>(view(rows));
              entry.put("title", rows.getString("snapshot_title"));
              feedback.add(entry);
            }
          }
          return Map.of(
              "summary",
              summary,
              "items",
              List.copyOf(feedback),
              "page",
              currentPage,
              "pages",
              pages);
        });
  }

  // 买家评分的读取沿用订单参与者校验，避免通过评价编号获取其他人的交易信息。
  public Map<String, Integer> buyerRating(long id, campusloop.authorization.AccessSubject subject) {
    return database.snapshot(c -> {
      // 单笔评分仅供填写者在订单内确认，买家主页展示聚合结果。
      var order = OrderRepository.authorized(c, id, subject);
      if (order.sellerId() != subject.userId())
        throw new campusloop.application.BusinessException(403, "订单内的买家评分仅由填写者查看。");
      try (var query = Sql.prepare(c, "SELECT rating FROM trade_buyer_feedback WHERE order_id=?", id);
          var row = query.executeQuery()) {
        return row.next() ? Map.of("rating", row.getInt(1)) : Map.of();
      }
    });
  }

  public static Map<String, Object> summary(Connection connection, long seller)
      throws SQLException {
    try (var statement =
            Sql.prepare(
                connection,
                "SELECT COUNT(*),COALESCE(SUM(rating),0) FROM trade_feedback WHERE seller_id=? AND"
                    + " visible=TRUE",
                seller);
        var rows = statement.executeQuery()) {
      rows.next();
      long count = rows.getLong(1);
      String average =
          count == 0
              ? ""
              : BigDecimal.valueOf(rows.getLong(2))
                  .divide(BigDecimal.valueOf(count), 1, RoundingMode.HALF_UP)
                  .toPlainString();
      return Map.of("count", count, "average", average);
    }
  }

  private static Map<String, Object> view(java.sql.ResultSet rows) throws SQLException {
    return Map.of(
        "id",
        rows.getLong("id"),
        "rating",
        rows.getInt("rating"),
        "content",
        rows.getString("content"),
        "visible",
        rows.getBoolean("visible"),
        "buyer",
        rows.getString("display_name"),
        "time",
        rows.getObject("created_at", LocalDateTime.class)
            .format(DateTimeFormatter.ofPattern("MM-dd HH:mm")));
  }
}

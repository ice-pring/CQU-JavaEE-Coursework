package campusloop.persistence;

import campusloop.application.BusinessException;
import campusloop.authorization.*;
import campusloop.domain.OrderRecord;
import campusloop.domain.OrderStatus;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class OrderRepository {
  private final Database database;

  public OrderRepository(Database database) {
    this.database = database;
  }

  public OrderRecord get(long id, long actor) {
    return get(id, AccessSubject.assigned(actor));
  }

  public OrderRecord get(long id, AccessSubject subject) {
    return database.snapshot(c -> authorized(c, id, subject));
  }

  public List<String> photos(long id, AccessSubject subject) {
    return database.snapshot(
        c -> {
          var order = authorized(c, id, subject);
          return GalleryStore.order(c, id, order.image());
        });
  }

  public static OrderRecord authorized(Connection c, long id, AccessSubject subject)
      throws SQLException {
    OrderRecord order = get(c, id, false);
    PolicyState state = PolicyState.actor(c, subject.userId());
    if (!AccessControl.allows(state, subject, Permission.ORDER_READ, AccessTarget.order(order)))
      throw new BusinessException(404, "这笔订单暂时找不到了。");
    return order;
  }

  public static void requireParticipant(OrderRecord order, long actor) {
    if (actor != order.buyerId() && actor != order.sellerId())
      throw new BusinessException(404, "这笔订单暂时找不到了。");
  }

  public static OrderRecord get(Connection connection, long id, boolean lock) throws SQLException {
    try (var statement =
            Sql.prepare(
                connection,
                "SELECT * FROM trade_order WHERE id=?" + (lock ? " FOR UPDATE" : ""),
                id);
        var rows = statement.executeQuery()) {
      if (!rows.next()) throw new BusinessException(404, "这笔订单暂时找不到了。");
      return map(rows);
    }
  }

  public List<OrderRecord> list(long actor, String side) {
    return database.read(
        connection -> {
          String predicate =
              switch (side) {
                case "selling" -> "seller_id=?";
                case "buying" -> "buyer_id=?";
                default -> "(buyer_id=? OR seller_id=?)";
              };
          Object[] parameters =
              "all".equals(side) ? new Object[] {actor, actor} : new Object[] {actor};
          List<OrderRecord> orders = new ArrayList<>();
          try (var statement =
                  Sql.prepare(
                      connection,
                      "SELECT * FROM trade_order WHERE "
                          + predicate
                          + " ORDER BY created_at DESC,id DESC LIMIT 100",
                      parameters);
              var rows = statement.executeQuery()) {
            while (rows.next()) orders.add(map(rows));
          }
          return List.copyOf(orders);
        });
  }

  // 买入卖出视角、阶段与关键词共同限定总数和数据，分页避免静默截断历史订单。
  public Map<String, Object> page(long actor, String side, String state, String keyword, int page) {
    return page(AccessSubject.assigned(actor), side, state, keyword, page, false);
  }

  public Map<String, Object> page(
      AccessSubject subject,
      String side,
      String state,
      String keyword,
      int page,
      boolean oversight) {
    long actor = subject.userId();
    ReadSelection.validateOrders(side, state, keyword);
    MemberRepository.page(page);
    return database.snapshot(
        connection -> {
          var scope =
              AccessControl.scope(
                  connection,
                  subject,
                  Permission.ORDER_READ,
                  new ScopePolicies.Columns(
                      "buyer_id", "seller_id", "snapshot_campus", "listing_id"));
          var selected = ReadSelection.orders(scope, actor, side, state, keyword, oversight);
          String where = selected.where();
          List<Object> parameters = new ArrayList<>(selected.arguments());
          long total;
          try (var statement =
                  Sql.prepare(
                      connection,
                      "SELECT COUNT(*) FROM trade_order" + where,
                      parameters.toArray());
              var rows = statement.executeQuery()) {
            rows.next();
            total = rows.getLong(1);
          }
          java.math.BigDecimal completedAmount;
          try (var statement =
                  Sql.prepare(
                      connection,
                      "SELECT COALESCE(SUM(CASE WHEN status='COMPLETED' THEN snapshot_price ELSE 0"
                          + " END),0) FROM trade_order"
                          + where,
                      parameters.toArray());
              var rows = statement.executeQuery()) {
            rows.next();
            completedAmount = rows.getBigDecimal(1);
          }
          long pages = Math.max(1, (total + 9) / 10);
          int currentPage = (int) Math.min(page, pages);
          parameters.add(10);
          parameters.add((currentPage - 1) * 10);
          List<OrderRecord> orders = new ArrayList<>();
          try (var statement =
                  Sql.prepare(
                      connection,
                      "SELECT * FROM trade_order"
                          + where
                          + " ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",
                      parameters.toArray());
              var rows = statement.executeQuery()) {
            while (rows.next()) orders.add(map(rows));
          }
          return Map.of(
              "items",
              List.copyOf(orders),
              "total",
              total,
              "page",
              currentPage,
              "pages",
              pages,
              "completedAmount",
              completedAmount.setScale(2).toPlainString());
        });
  }

  public List<Map<String, Object>> events(long order, long actor) {
    return events(order, AccessSubject.assigned(actor));
  }

  public List<Map<String, Object>> events(long order, AccessSubject subject) {
    return database.snapshot(
        c -> {
          authorized(c, order, subject);
          List<Map<String, Object>> result = new ArrayList<>();
          try (var statement =
                  Sql.prepare(
                      c,
                      "SELECT e.*,COALESCE(u.display_name,'系统维护') display_name FROM order_event e"
                          + " LEFT JOIN app_user u ON e.actor_id=u.id WHERE order_id=? ORDER BY"
                          + " e.created_at DESC,e.id DESC",
                      order);
              var rows = statement.executeQuery()) {
            while (rows.next())
              result.add(
                  Map.of(
                      "label",
                      rows.getString("label"),
                      "description",
                      rows.getString("description"),
                      "actor",
                      rows.getString("display_name"),
                      "time",
                      rows.getObject("created_at", LocalDateTime.class)
                          .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))));
          }
          return List.copyOf(result);
        });
  }

  public long unread(AccessSubject subject) {
    return database.snapshot(
        c -> {
          var policy = PolicyState.actor(c, subject.userId());
          if (!AccessControl.allows(
              policy, subject, Permission.PERSONAL, AccessTarget.entryPoint())) return 0L;
          try (var statement =
                  Sql.prepare(
                      c,
                      "SELECT COUNT(*) FROM user_message WHERE user_id=? AND is_read=FALSE",
                      subject.userId());
              var rows = statement.executeQuery()) {
            rows.next();
            return rows.getLong(1);
          }
        });
  }

  public List<Map<String, Object>> messages(long actor) {
    return database.read(
        connection -> {
          List<Map<String, Object>> result = new ArrayList<>();
          try (var statement =
                  Sql.prepare(
                      connection,
                      "SELECT * FROM user_message WHERE user_id=? ORDER BY created_at DESC,id DESC"
                          + " LIMIT 100",
                      actor);
              var rows = statement.executeQuery()) {
            while (rows.next()) {
              Map<String, Object> message = new LinkedHashMap<>();
              message.put("id", rows.getLong("id"));
              message.put("orderId", rows.getObject("order_id"));
              message.put("title", rows.getString("title"));
              message.put("body", rows.getString("body"));
              message.put("read", rows.getBoolean("is_read"));
              message.put(
                  "time",
                  rows.getObject("created_at", LocalDateTime.class)
                      .format(DateTimeFormatter.ofPattern("MM-dd HH:mm")));
              result.add(message);
            }
          }
          return List.copyOf(result);
        });
  }

  public long unread(long actor) {
    if (actor == 0) return 0;
    return database.read(
        connection -> {
          try (var statement =
                  Sql.prepare(
                      connection,
                      "SELECT COUNT(*) FROM user_message WHERE user_id=? AND is_read=FALSE",
                      actor);
              var rows = statement.executeQuery()) {
            rows.next();
            return rows.getLong(1);
          }
        });
  }

  private static OrderRecord map(ResultSet rows) throws SQLException {
    return new OrderRecord(
        rows.getLong("id"),
        rows.getLong("listing_id"),
        rows.getLong("buyer_id"),
        rows.getLong("seller_id"),
        OrderStatus.valueOf(rows.getString("status")),
        rows.getString("snapshot_title"),
        rows.getBigDecimal("snapshot_price"),
        rows.getString("snapshot_condition"),
        rows.getString("snapshot_defects"),
        rows.getString("snapshot_image"),
        rows.getString("snapshot_campus"),
        rows.getString("snapshot_pickup"),
        rows.getInt("content_version"),
        rows.getObject("created_at", LocalDateTime.class),
        rows.getObject("updated_at", LocalDateTime.class),
        rows.getInt("row_version"),
        rows.getObject("accept_deadline", LocalDateTime.class),
        rows.getString("delivery_method"),
        rows.getString("snapshot_model"));
  }
}

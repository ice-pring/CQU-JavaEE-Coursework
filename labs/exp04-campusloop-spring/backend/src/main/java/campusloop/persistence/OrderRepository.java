package campusloop.persistence;

import campusloop.application.BusinessException;
import campusloop.application.PageRequest;
import campusloop.authorization.*;
import campusloop.domain.OrderRecord;
import campusloop.domain.OrderStatus;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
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

  // 先以订单权限检查访问者，再从快照中读取保存的图片路径。
  public List<String> photos(long id, AccessSubject subject) {
    return database.snapshot(
        c -> {
          var order = authorized(c, id, subject);
          requireParticipant(order, subject.userId());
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
    return page(AccessSubject.assigned(actor), side, state, keyword, new PageRequest(page, PageRequest.DEFAULT_SIZE), false);
  }

  public Map<String, Object> page(
      AccessSubject subject,
      String side,
      String state,
      String keyword,
      PageRequest paging,
      boolean oversight) {
    long actor = subject.userId();
    ReadSelection.validateOrders(side, state, keyword);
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
          long total, buying, selling;
          java.math.BigDecimal completedAmount;
          List<Object> aggregateArgs = new ArrayList<>(List.of(actor, actor));
          aggregateArgs.addAll(parameters);
          try (var statement =
                  Sql.prepare(
                      connection,
                      """
                      SELECT COUNT(*) total, COUNT(CASE WHEN buyer_id=? THEN 1 END) buying,
                             COUNT(CASE WHEN seller_id=? THEN 1 END) selling,
                             COALESCE(SUM(CASE WHEN status='COMPLETED' THEN snapshot_price ELSE 0 END),0) amount
                      FROM trade_order
                      """ + where,
                      aggregateArgs.toArray());
              var rows = statement.executeQuery()) {
            rows.next();
            total = rows.getLong(1);
            buying = rows.getLong(2);
            selling = rows.getLong(3);
            completedAmount = rows.getBigDecimal(4);
          }
          long pages = paging.pages(total);
          int currentPage = paging.current(total);
          parameters.add(paging.size());
          parameters.add(paging.offset(currentPage));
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
              "buyingTotal", buying,
              "sellingTotal", selling,
              "completedAmount",
              completedAmount.setScale(2).toPlainString());
        });
  }

  // 先还原当前筛选与选择范围，再在授权后的订单集合内应用逐笔勾选。
  public List<OrderRecord> personalExport(AccessSubject subject, String side, String state, String keyword,
      String selection, List<Long> included, List<Long> excluded, int limit) {
    long actor = subject.userId();
    return database.snapshot(c -> {
      var scope = AccessControl.scope(c, subject, Permission.ORDER_READ,
          new ScopePolicies.Columns("buyer_id", "seller_id", "snapshot_campus", "listing_id"));
      var visible = ReadSelection.orders(scope, actor, side, state, keyword, false);
      var parameters = new ArrayList<>(visible.arguments());
      String filter = switch (selection) {
        case "all" -> "TRUE";
        case "none" -> "FALSE";
        case "buying" -> "buyer_id=?";
        case "selling" -> "seller_id=?";
        default -> throw new BusinessException(400, "请选择有效的导出范围。");
      };
      if ("buying".equals(selection) || "selling".equals(selection)) parameters.add(actor);
      // 跨页范围、手动勾选与排除均须叠加当前用户和页面筛选条件。
      if (!included.isEmpty()) {
        filter += " OR id IN (" + String.join(",", Collections.nCopies(included.size(), "?")) + ")";
        parameters.addAll(included);
      }
      String where = visible.where() + " AND (" + filter + ")";
      if (!excluded.isEmpty()) {
        where += " AND id NOT IN (" + String.join(",", Collections.nCopies(excluded.size(), "?")) + ")";
        parameters.addAll(excluded);
      }
      // 多取一条用来判断是否超限，下载成功的文件应包含所有选中的记录。
      parameters.add(limit + 1);
      var orders = new ArrayList<OrderRecord>();
      try (var statement = Sql.prepare(c, "SELECT * FROM trade_order" + where
          + " ORDER BY created_at DESC,id DESC LIMIT ?", parameters.toArray()); var rows = statement.executeQuery()) {
        while (rows.next()) {
          if (orders.size() == limit) throw new BusinessException(422, "导出记录过多，请缩小筛选范围。");
          orders.add(map(rows));
        }
      }
      return orders;
    });
  }

  public List<Map<String, Object>> events(long order, long actor) {
    return events(order, AccessSubject.assigned(actor));
  }

  public List<Map<String, Object>> events(long order, AccessSubject subject) {
    return database.snapshot(
        c -> {
          authorized(c, order, subject);
          return events(c, order);
        });
  }

  // 按记录顺序提供订单的业务事件，详情可据此显示各阶段的操作时间。
  public static List<Map<String, Object>> events(Connection c, long order) throws SQLException {
    List<Map<String, Object>> result = new ArrayList<>();
    try (var statement = Sql.prepare(c, """
             SELECT e.id,e.action,e.label,e.description,e.created_at,COALESCE(u.display_name,'系统') display_name
             FROM order_event e LEFT JOIN app_user u ON e.actor_id=u.id
             WHERE e.order_id=? ORDER BY e.created_at DESC,e.id DESC
             """, order); var rows = statement.executeQuery()) {
      while (rows.next()) result.add(Map.of("id", rows.getLong("id"), "action", rows.getString("action"),
          "label", rows.getString("label"), "description", rows.getString("description"),
          "actor", rows.getString("display_name"), "time",
          rows.getObject("created_at", LocalDateTime.class).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))));
    }
    return List.copyOf(result);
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
        rows.getString("snapshot_model"),
        rows.getString("snapshot_category"),
        rows.getString("snapshot_description"));
  }
}

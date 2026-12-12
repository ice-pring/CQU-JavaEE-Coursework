package campusloop.persistence;

import campusloop.application.BusinessException;
import campusloop.application.PageRequest;
import campusloop.authorization.*;
import campusloop.domain.Listing;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

// 个人工作区的读模型：计数、待办与分页在同一快照内计算，所有查询绑定当前用户。
public final class MemberRepository {
  public static final int PAGE_SIZE = 10;
  public static final Set<String> LISTING_STATES =
      Set.of("all", "AVAILABLE", "PENDING_REVIEW", "WITHDRAWN", "RESERVED", "SOLD");
  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm");
  private final Database database;

  public MemberRepository(Database database) {
    this.database = database;
  }

  public Map<String, Object> home(long actor) {
    return home(AccessSubject.assigned(actor));
  }

  // 在同一读取快照内组装概览、待办及评价，统计范围与相应列表保持一致。
  // 个人中心计数使用当前权限范围，让待处理提示与实际可见的列表一致。
  public Map<String, Object> home(AccessSubject subject) {
    long actor = subject.userId();
    return database.snapshot(
        connection -> {
          PolicyState policy = AccessControl.personal(connection, subject);
          var listingScope =
              ScopePolicies.union(
                  policy,
                  subject,
                  Permission.LISTING_READ,
                  new ScopePolicies.Columns("seller_id", null, "campus", "id"));
          var orderScope =
              ScopePolicies.union(
                  policy,
                  subject,
                  Permission.ORDER_READ,
                  new ScopePolicies.Columns(
                      "buyer_id", "seller_id", "snapshot_campus", "listing_id"));
          Map<String, Object> result = new LinkedHashMap<>();
          result.put(
              "listings",
              scopedCount(
                  connection,
                  "SELECT COUNT(*) FROM listing WHERE seller_id=? AND status<>'DELETED'",
                  listingScope,
                  actor));
          result.put(
              "available",
              scopedCount(
                  connection,
                  "SELECT COUNT(*) FROM listing WHERE seller_id=? AND status='AVAILABLE'",
                  listingScope,
                  actor));
          result.put(
              "ongoing",
              scopedCount(
                  connection,
                  "SELECT COUNT(*) FROM trade_order WHERE (buyer_id=? OR seller_id=?) AND status"
                      + " NOT IN ('COMPLETED','CANCELLED','EXPIRED')",
                  orderScope,
                  actor,
                  actor));
          result.put(
              "completed",
              scopedCount(
                  connection,
                  "SELECT COUNT(*) FROM trade_order WHERE (buyer_id=? OR seller_id=?) AND"
                      + " status='COMPLETED'",
                  orderScope,
                  actor,
                  actor));
          // 收藏概览与列表使用相同的公开状态和隐藏范围，预订及成交记录继续计入。
          result.put(
              "favorites",
              scalar(
                  connection,
                  "SELECT COUNT(*) FROM favorite f JOIN listing l ON l.id=f.listing_id"
                      + " WHERE f.user_id=? AND l.status IN ('AVAILABLE','RESERVED','SOLD')"
                      + " AND NOT EXISTS(SELECT 1 FROM listing_hidden h WHERE h.user_id=f.user_id"
                      + " AND h.listing_id=f.listing_id)",
                  actor));
          result.put(
              "unread",
              scalar(
                  connection,
                  "SELECT COUNT(*) FROM user_message WHERE user_id=? AND is_read=FALSE",
                  actor));
          result.put("rating", FeedbackRepository.summary(connection, actor));
          var taskScope =
              ScopePolicies.union(
                  policy,
                  subject,
                  Permission.ORDER_READ,
                  new ScopePolicies.Columns(
                      "o.buyer_id", "o.seller_id", "o.snapshot_campus", "o.listing_id"));
          List<Object> arguments = new ArrayList<>(List.of(actor, actor, actor));
          arguments.addAll(taskScope.parameters());
          arguments.add(actor);
          arguments.add(actor);
          List<Map<String, Object>> tasks = new ArrayList<>();
          try (var statement =
                  Sql.prepare(
                      connection,
                      "SELECT o.* FROM trade_order o WHERE (o.buyer_id=? OR o.seller_id=?) AND"
                          + " (o.status NOT IN ('COMPLETED','CANCELLED','EXPIRED') OR (o.buyer_id=?"
                          + " AND o.status='COMPLETED' AND NOT EXISTS(SELECT 1 FROM trade_feedback"
                          + " f WHERE f.order_id=o.id))) AND "
                          + taskScope.sql()
                          + " ORDER BY CASE WHEN (o.seller_id=? AND o.status IN"
                          + " ('REQUESTED','WAITING_HANDOVER')) OR (o.buyer_id=? AND o.status IN"
                          + " ('WAITING_CONFIRMATION','COMPLETED')) THEN 0 ELSE 1 END,o.updated_at"
                          + " DESC,o.id DESC LIMIT 6",
                      arguments.toArray());
              var rows = statement.executeQuery()) {
            while (rows.next()) {
              String status = rows.getString("status");
              boolean buyer = rows.getLong("buyer_id") == actor;
              boolean waiting =
                  buyer && Set.of("REQUESTED", "WAITING_HANDOVER").contains(status)
                      || !buyer && "WAITING_CONFIRMATION".equals(status);
              Permission action =
                  switch (status) {
                    case "REQUESTED" -> Permission.ORDER_ACCEPT;
                    case "WAITING_HANDOVER" -> Permission.ORDER_HANDOVER;
                    case "WAITING_CONFIRMATION" -> Permission.ORDER_CONFIRM;
                    default -> Permission.FEEDBACK;
                  };
              var target =
                  new AccessTarget(
                      "ORDER",
                      rows.getLong("id"),
                      rows.getLong("buyer_id"),
                      rows.getLong("seller_id"),
                      rows.getString("snapshot_campus"),
                      rows.getLong("listing_id"),
                      false);
              boolean readOnly = !waiting && !AccessControl.allows(policy, subject, action, target);
              String label =
                  readOnly
                      ? "查看订单进度"
                      : switch (status) {
                        case "REQUESTED" -> buyer ? "等待卖家接单" : "确认是否接单";
                        case "WAITING_HANDOVER" -> buyer ? "等待卖家交付" : "安排线下交付";
                        case "WAITING_CONFIRMATION" -> buyer ? "检查商品并确认" : "等待买家确认";
                        default -> "留下成交评价";
                      };
              String icon =
                  waiting || readOnly
                      ? "schedule"
                      : status.equals("COMPLETED") ? "star" : "handshake";
              tasks.add(
                  Map.of(
                      "label",
                      label,
                      "title",
                      rows.getString("snapshot_title"),
                      "icon",
                      icon,
                      "path",
                      "/orders?id=" + rows.getLong("id"),
                      "waiting",
                      waiting || readOnly,
                      "statusLabel",
                      readOnly ? "只读查看" : waiting ? "等待对方" : "待处理"));
            }
          }
          long withdrawn =
              scopedCount(
                  connection,
                  "SELECT COUNT(*) FROM listing WHERE seller_id=? AND status='WITHDRAWN'",
                  listingScope,
                  actor);
          if (withdrawn > 0)
            tasks.add(
                0,
                Map.of(
                    "label",
                    "查看下架商品",
                    "title",
                    withdrawn + "件已下架商品",
                    "icon",
                    "edit",
                    "path",
                    "/mine?status=WITHDRAWN",
                    "waiting",
                    false,
                    "statusLabel",
                    "待查看"));
          result.put("tasks", List.copyOf(tasks));
          return Map.copyOf(result);
        });
  }

  private static long scopedCount(
      Connection c, String sql, ScopePolicies.Predicate scope, Long... actors) throws SQLException {
    List<Object> parameters = new ArrayList<>(List.of(actors));
    parameters.addAll(scope.parameters());
    return scalar(c, sql + " AND " + scope.sql(), parameters.toArray());
  }

  public Map<String, Object> mine(long actor, String state, int page) {
    return mine(AccessSubject.assigned(actor), state, new PageRequest(page, PageRequest.DEFAULT_SIZE));
  }

  // 收藏状态由账号和商品共同确定，保存和取消均只影响当前账号。
  public void favorite(AccessSubject subject, long listing, boolean saved, LocalDateTime now) {
    database.transaction(connection -> {
      AccessControl.personal(connection, subject);
      var item = CatalogRepository.get(connection, listing, true);
      if (!Set.of("AVAILABLE", "RESERVED", "SOLD").contains(item.status()))
        throw new BusinessException(404, "这件商品暂时找不到了。");
      // 接口提交目标状态，重复请求不会反转收藏结果。
      if (saved) Sql.update(connection,
          "MERGE INTO favorite(user_id,listing_id,created_at) KEY(user_id,listing_id) VALUES(?,?,?)",
          subject.userId(), listing, now);
      else Sql.update(connection, "DELETE FROM favorite WHERE user_id=? AND listing_id=?", subject.userId(), listing);
      return null;
    });
  }

  public Map<String, Object> mine(AccessSubject subject, String state, PageRequest paging) {
    long actor = subject.userId();
    if (!LISTING_STATES.contains(state)) throw new BusinessException(400, "请选择有效的商品状态。");
    return database.snapshot(
        connection -> {
          var scope =
              AccessControl.scope(
                  connection,
                  subject,
                  Permission.LISTING_READ,
                  new ScopePolicies.Columns("l.seller_id", null, "l.campus", "l.id"));
          Map<String, Long> counts = new LinkedHashMap<>();
          for (String key : LISTING_STATES) counts.put(key, 0L);
          long all = 0;
          List<Object> countParameters = new ArrayList<>(List.of(actor));
          countParameters.addAll(scope.parameters());
          try (var statement =
                  Sql.prepare(
                      connection,
                      "SELECT status,COUNT(*) FROM listing l WHERE seller_id=? AND status<>'DELETED' AND "
                          + scope.sql()
                          + " GROUP BY status",
                      countParameters.toArray());
              var rows = statement.executeQuery()) {
            while (rows.next()) {
              counts.put(rows.getString(1), rows.getLong(2));
              all += rows.getLong(2);
            }
          }
          counts.put("all", all);
          long total = counts.get(state);
          int currentPage = paging.current(total);
          String predicate =
              " WHERE l.seller_id=? AND l.status<>'DELETED' AND "
                  + scope.sql()
                  + ("all".equals(state) ? "" : " AND l.status=?");
          List<Object> parameters = new ArrayList<>(countParameters);
          if (!"all".equals(state)) parameters.add(state);
          parameters.add(paging.size());
          parameters.add(paging.offset(currentPage));
          List<Map<String, Object>> items = new ArrayList<>();
          // 大页一次取出商品与卖家资料，权限策略在同一快照内复用。
          var policy = PolicyState.actor(connection, actor);
          try (var statement =
                  Sql.prepare(
                      connection,
                      "SELECT l.*,u.display_name,u.avatar_color,(SELECT e.reason FROM listing_event e WHERE e.listing_id=l.id"
                          + " AND e.action='reject' AND e.content_version=l.content_version ORDER"
                          + " BY e.id DESC LIMIT 1) AS last_reason,(SELECT r.order_id FROM"
                          + " active_reservation r WHERE r.listing_id=l.id) AS current_order FROM"
                          + " listing l JOIN app_user u ON u.id=l.seller_id"
                          + predicate
                          + " ORDER BY l.published_at DESC,l.id DESC LIMIT ? OFFSET ?",
                      parameters.toArray());
              var rows = statement.executeQuery()) {
            while (rows.next()) {
              Map<String, Object> item = new LinkedHashMap<>();
              Listing listing = CatalogRepository.map(rows);
              item.put("listing", listing);
              boolean editable =
                  AccessControl.allows(
                      policy, subject, Permission.LISTING_EDIT, AccessTarget.listing(listing));
              item.put("canEdit", editable);
              item.put(
                  "canResubmit",
                  editable
                      && AccessControl.allows(
                          policy,
                          subject,
                          Permission.LISTING_PUBLISH,
                          AccessTarget.draft(actor, listing.campus())));
              item.put("reason", rows.getString("last_reason"));
              item.put("orderId", rows.getObject("current_order"));
              items.add(item);
            }
          }
          return Map.of(
              "counts",
              Map.copyOf(counts),
              "items",
              List.copyOf(items),
              "total",
              total,
              "page",
              currentPage,
              "pages",
              paging.pages(total));
        });
  }

  public List<Map<String, Object>> history(long listing, long actor) {
    return history(listing, AccessSubject.assigned(actor));
  }

  public List<Map<String, Object>> history(long listing, AccessSubject subject) {
    long actor = subject.userId();
    return database.snapshot(
        connection -> {
          Listing item = CatalogRepository.get(connection, listing, false);
          var policy = PolicyState.actor(connection, actor);
          if (!AccessControl.allows(
                  policy, subject, Permission.LISTING_READ, AccessTarget.listing(item))
              && !AccessControl.allows(
                  policy, subject, Permission.REVIEW_READ, AccessTarget.listing(item)))
            throw new BusinessException(404, "这件商品暂时找不到了。");
          List<Map<String, Object>> history = new ArrayList<>();
          try (var statement =
                  Sql.prepare(
                      connection,
                      "SELECT e.*,u.display_name FROM listing_event e JOIN app_user u ON"
                          + " e.actor_id=u.id WHERE e.listing_id=? ORDER BY e.created_at DESC,e.id"
                          + " DESC",
                      listing);
              var rows = statement.executeQuery()) {
            while (rows.next())
              history.add(
                  Map.of(
                      "label",
                      rows.getString("label"),
                      "reason",
                      rows.getString("reason"),
                      "actor",
                      rows.getString("display_name"),
                      "version",
                      rows.getInt("content_version"),
                      "time",
                      rows.getObject("created_at", LocalDateTime.class).format(TIME)));
          }
          return List.copyOf(history);
        });
  }

  public Map<String, Object> profile(long actor) {
    return database.read(
        connection -> {
          try (var statement =
                  Sql.prepare(
                      connection, "SELECT bio,row_version FROM app_user WHERE id=?", actor);
              var rows = statement.executeQuery()) {
            if (!rows.next()) throw new BusinessException(401, "请重新登录后继续。");
            return Map.of("bio", rows.getString(1), "version", rows.getInt(2));
          }
        });
  }

  public Map<String, Object> profile(AccessSubject subject) {
    return database.snapshot(
        c -> {
          AccessControl.personal(c, subject);
          try (var statement =
                  Sql.prepare(
                      c, "SELECT bio,row_version,display_name,campus,avatar_color FROM app_user WHERE id=?", subject.userId());
              var rows = statement.executeQuery()) {
            rows.next();
            return Map.of("bio", rows.getString(1), "version", rows.getInt(2),
                "name", rows.getString(3), "campus", rows.getString(4), "color", rows.getString(5));
          }
        });
  }

  public Map<String, Object> inbox(long actor, String kind, boolean unread, int page) {
    return inbox(AccessSubject.assigned(actor), kind, unread, page);
  }

  // 通知分页把类型筛选和未读条件带到查询，同时保留导航使用的汇总计数。
  public Map<String, Object> inbox(AccessSubject subject, String kind, boolean unread, int page) {
    long actor = subject.userId();
    if (!Set.of("all", "trade", "listing", "system").contains(kind))
      throw new BusinessException(400, "消息筛选条件无效。");
    page(page);
    return database.snapshot(
        connection -> {
          AccessControl.personal(connection, subject);
          String where =
              " WHERE user_id=?"
                  + (unread ? " AND is_read=FALSE" : "")
                  + switch (kind) {
                    case "trade" -> " AND order_id IS NOT NULL";
                    case "listing" -> " AND listing_id IS NOT NULL";
                    case "system" -> " AND order_id IS NULL AND listing_id IS NULL";
                    default -> "";
                  };
          long total = scalar(connection, "SELECT COUNT(*) FROM user_message" + where, actor);
          long pages = Math.max(1, (total + 19) / 20);
          int currentPage = (int) Math.min(page, pages);
          List<Map<String, Object>> messages = new ArrayList<>();
          try (var statement =
                  Sql.prepare(
                      connection,
                      "SELECT m.*,l.status AS listing_status FROM user_message m"
                          + " LEFT JOIN listing l ON l.id=m.listing_id"
                          + where
                          + " ORDER BY m.created_at DESC,m.id DESC LIMIT ? OFFSET ?",
                      actor,
                      20,
                      (currentPage - 1) * 20);
              var rows = statement.executeQuery()) {
            while (rows.next()) {
              Map<String, Object> item = new LinkedHashMap<>();
              item.put("id", rows.getLong("id"));
              item.put("title", rows.getString("title"));
              item.put("body", rows.getString("body"));
              item.put("read", rows.getBoolean("is_read"));
              item.put("orderId", rows.getObject("order_id"));
              item.put("listingId", rows.getObject("listing_id"));
              item.put("listingDeleted", "DELETED".equals(rows.getString("listing_status")));
              item.put("time", rows.getObject("created_at", LocalDateTime.class).format(TIME));
              messages.add(item);
            }
          }
          return Map.of(
              "messages",
              List.copyOf(messages),
              "total",
              total,
              "page",
              currentPage,
              "pages",
              pages,
              "unreadTotal",
              scalar(connection, "SELECT COUNT(*) FROM user_message WHERE user_id=? AND is_read=FALSE", actor));
        });
  }

  public void readMessage(long actor, long id) {
    readMessage(AccessSubject.assigned(actor), id);
  }

  public void readMessage(AccessSubject subject, long id) {
    long actor = subject.userId();
    database.transaction(
        connection -> {
          AccessControl.personal(connection, subject);
          // 所有消息写入均带接收人条件；伪造ID无法改变他人的已读状态。
          if (scalar(
                  connection,
                  "SELECT COUNT(*) FROM user_message WHERE id=? AND user_id=?",
                  id,
                  actor)
              == 0) throw new BusinessException(404, "这条消息暂时找不到了。");
          Sql.update(
              connection,
              "UPDATE user_message SET is_read=TRUE WHERE id=? AND user_id=?",
              id,
              actor);
          return null;
        });
  }

  public void readAll(AccessSubject subject) {
    database.transaction(
        c -> {
          AccessControl.personal(c, subject);
          Sql.update(
              c,
              "UPDATE user_message SET is_read=TRUE WHERE user_id=? AND is_read=FALSE",
              subject.userId());
          return null;
        });
  }

  public static void page(int value) {
    if (value < 1 || value > 100_000) throw new BusinessException(400, "页码超出范围，请从列表重新进入。");
  }

  private static long scalar(Connection connection, String sql, Object... parameters)
      throws SQLException {
    try (var statement = Sql.prepare(connection, sql, parameters);
        var rows = statement.executeQuery()) {
      rows.next();
      return rows.getLong(1);
    }
  }
}

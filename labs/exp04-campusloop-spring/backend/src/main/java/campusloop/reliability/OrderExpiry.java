package campusloop.reliability;

import campusloop.authorization.AccessTarget;
import campusloop.authorization.AuditStore;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.Database;
import campusloop.persistence.OrderRepository;
import campusloop.persistence.Sql;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

// 超时关闭只处理尚未接单的订单，和正常履约采用相同的商品→订单锁顺序。
public final class OrderExpiry {
  public record Batch(int inspected, List<Long> closedOrders, int failed) {
    public int closed() { return closedOrders.size(); }
  }

  private final Database database;
  private final Clock clock;
  private final NotificationEvents notifications;

  public OrderExpiry(Database database, Clock clock, NotificationEvents notifications) {
    this.database = database;
    this.clock = clock;
    this.notifications = notifications;
  }

  // 分批选取到期候选，逐单在事务内复查，避免一次维护长时间占用资源。
  public Batch expireDue(int limit) {
    if (limit < 1 || limit > 100) throw new IllegalArgumentException("每批关闭1—100笔到期订单");
    List<Long> candidates =
        database.read(
            c -> {
              List<Long> ids = new ArrayList<>();
              try (var statement =
                      Sql.prepare(
                          c,
                          "SELECT id FROM trade_order WHERE status='REQUESTED' AND"
                              + " COALESCE(accept_deadline,DATEADD('MINUTE',30,created_at))<=?"
                              + " ORDER BY accept_deadline,id LIMIT ?",
                          LocalDateTime.now(clock),
                          limit);
                  var rows = statement.executeQuery()) {
                while (rows.next()) ids.add(rows.getLong(1));
              }
              return List.copyOf(ids);
            });
    var closed = new ArrayList<Long>();
    int failed = 0;
    for (long id : candidates) {
      try {
        if (close(id)) closed.add(id);
      } catch (RuntimeException error) {
        failed++;
        System.getLogger(getClass().getName())
            .log(System.Logger.Level.WARNING, "订单 #" + id + "超时处理待重试", error);
      }
    }
    return new Batch(candidates.size(), List.copyOf(closed), failed);
  }

  // 单笔到期回收复用同一状态检查与释放逻辑，避免与接单并发时产生两个结果。
  public boolean expireOne(long id) {
    boolean closed = close(id);
    notifications.deliverSoon();
    return closed;
  }

  // 与正常履约保持商品到订单的锁顺序；只有仍未接单且已到期的预订才自动关闭。
  private boolean close(long id) {
    return database.transaction(
        c -> {
          var before = OrderRepository.get(c, id, false);
          var listing = CatalogRepository.get(c, before.listingId(), true);
          var order = OrderRepository.get(c, id, true);
          LocalDateTime now = LocalDateTime.now(clock);
          if (!order.overdue(now)) return false;
          // 预订是交易排他性的依据；发现损坏先保留现场，交由一致性检查定位。
          if (!"RESERVED".equals(listing.status())
              || Sql.update(
                      c,
                      "DELETE FROM active_reservation WHERE listing_id=? AND order_id=?",
                      listing.id(),
                      id)
                  != 1) throw new IllegalStateException("订单预订关系异常，超时关闭需要先核验数据");
          Sql.update(
              c,
              "UPDATE trade_order SET status='EXPIRED',row_version=row_version+1,updated_at=? WHERE"
                  + " id=?",
              now,
              id);
          var seller = CatalogRepository.user(c, order.sellerId());
          String next = seller.enabled() && !seller.frozen() ? "AVAILABLE" : "WITHDRAWN";
          Sql.update(
              c,
              "UPDATE listing SET status=?,row_version=row_version+1 WHERE id=?",
              next,
              listing.id());
          String description = "卖家未在" + order.getDeadlineLabel() + "前接单，系统已关闭订单并释放预订。";
          long event =
              Sql.insert(
                  c,
                  "INSERT INTO order_event(order_id,actor_id,action,label,description,created_at)"
                      + " VALUES(?,NULL,'expire','接单超时，订单关闭',?,?)",
                  id,
                  description,
                  now);
          notifications.append(
              c,
              "ORDER_EXPIRED",
              "ORDER",
              id,
              event,
              "接单超时，订单已关闭",
              "“" + order.title() + "”已超过接单时限。" + description,
              now,
              order.buyerId(),
              order.sellerId());
          AuditStore.system(
              c,
              "order:expire",
              AccessTarget.order(order),
              "订单 " + order.getNumber() + "接单超时关闭",
              "截止=" + order.deadline() + "；执行=" + now + "；商品状态=" + next,
              clock);
          return true;
        });
  }
}

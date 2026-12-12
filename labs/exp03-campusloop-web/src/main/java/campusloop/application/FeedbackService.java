package campusloop.application;

import campusloop.authorization.*;
import campusloop.domain.OrderStatus;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.Database;
import campusloop.persistence.OrderRepository;
import campusloop.persistence.Sql;
import java.time.Clock;
import java.time.LocalDateTime;

// 延续实验一：已完成订单的买家首次评价，冻结后的既有成交仍保留评价资格。
public final class FeedbackService {
  private final Database database;
  private final Clock clock;
  private final campusloop.reliability.NotificationEvents notifications;

  public FeedbackService(Database database, Clock clock) {
    this(database, clock, new campusloop.reliability.NotificationEvents(database, clock));
  }

  public FeedbackService(
      Database database, Clock clock, campusloop.reliability.NotificationEvents notifications) {
    this.database = database;
    this.clock = clock;
    this.notifications = notifications;
  }

  public long submit(long actor, long orderId, int rating, String suppliedContent) {
    return submit(AccessSubject.assigned(actor), orderId, rating, suppliedContent);
  }

  // 评价资格来自已完成订单的买家身份；重复提交相同评价沿用原结果。
  public long submit(AccessSubject subject, long orderId, int rating, String suppliedContent) {
    long actor = subject.userId();
    String content = suppliedContent == null ? "" : suppliedContent.strip();
    if (rating < 1 || rating > 5) throw new BusinessException(422, "请给出1—5星评分。");
    if (content.length() > 500) throw new BusinessException(422, "评价内容最多填写500个字。");
    long result =
        database.transaction(
            connection -> {
              if (!CatalogRepository.user(connection, actor).enabled())
                throw new BusinessException(403, "当前账号已停用。");
              // 评价只锁订单，并且不再请求商品锁，避免与履约命令形成反向锁依赖。
              var order = OrderRepository.get(connection, orderId, true);
              OrderRepository.requireParticipant(order, actor);
              return new AuthorizedActionProxy<>(
                      subject,
                      Permission.FEEDBACK,
                      AccessTarget.order(order),
                      c -> {
                        if (order.buyerId() != actor)
                          throw new BusinessException(403, "成交评价由本订单的买家填写。");
                        if (order.status() != OrderStatus.COMPLETED)
                          throw new BusinessException(409, "确认完成交易后，就可以留下评价。");
                        try (var statement =
                                Sql.prepare(
                                    connection,
                                    "SELECT id,rating,content FROM trade_feedback WHERE order_id=?",
                                    orderId);
                            var rows = statement.executeQuery()) {
                          if (rows.next()) {
                            if (rows.getInt("rating") == rating
                                && rows.getString("content").equals(content))
                              return rows.getLong("id");
                            throw new BusinessException(409, "这笔交易已经评价过，可以在订单中查看原评价。");
                          }
                        }
                        LocalDateTime now = LocalDateTime.now(clock);
                        long id =
                            Sql.insert(
                                connection,
                                "INSERT INTO"
                                    + " trade_feedback(order_id,buyer_id,seller_id,rating,content,created_at)"
                                    + " VALUES(?,?,?,?,?,?)",
                                orderId,
                                actor,
                                order.sellerId(),
                                rating,
                                content,
                                now);
                        long sourceEvent =
                            Sql.insert(
                                connection,
                                "INSERT INTO"
                                    + " order_event(order_id,actor_id,action,label,description,created_at)"
                                    + " VALUES(?,?,'feedback','买家已评价',?,?)",
                                orderId,
                                actor,
                                "买家为本次交接留下" + rating + "星评价。",
                                now);
                        notifications.append(
                            connection,
                            "ORDER_FEEDBACK",
                            "ORDER",
                            orderId,
                            sourceEvent,
                            "收到一条成交评价",
                            "“" + order.title() + "”的买家已留下" + rating + "星评价，可在订单中查看。",
                            now,
                            order.sellerId());
                        return id;
                      },
                      clock)
                  .run(connection);
            });
    notifications.deliverSoon();
    return result;
  }
}

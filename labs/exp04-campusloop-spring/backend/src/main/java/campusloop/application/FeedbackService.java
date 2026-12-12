package campusloop.application;

import campusloop.authorization.*;
import campusloop.domain.OrderStatus;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.Database;
import campusloop.persistence.OrderRepository;
import campusloop.persistence.Sql;
import java.time.Clock;
import java.time.LocalDateTime;

// 评价以已完成的订单为依据，买卖双方各提交一次。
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
    return submit(subject, orderId, rating, suppliedContent, null);
  }

  public long submit(AccessSubject subject, long orderId, int rating, String suppliedContent, Boolean conditionMatched) {
    // 成色为选填项，NULL 表示跳过，FALSE 表示买家明确反馈与快照有出入。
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
                                    "SELECT id,rating,content,condition_matched FROM trade_feedback WHERE order_id=?",
                                    orderId);
                            var rows = statement.executeQuery()) {
                          if (rows.next()) {
                            if (rows.getInt("rating") == rating
                                && rows.getString("content").equals(content)
                                && java.util.Objects.equals(rows.getObject("condition_matched", Boolean.class), conditionMatched))
                              return rows.getLong("id");
                            throw new BusinessException(409, "这笔交易已经评价过，可以在订单中查看原评价。");
                          }
                        }
                        LocalDateTime now = LocalDateTime.now(clock);
                        long id =
                            Sql.insert(
                                connection,
                                "INSERT INTO"
                                    + " trade_feedback(order_id,buyer_id,seller_id,rating,content,created_at,condition_matched)"
                                    + " VALUES(?,?,?,?,?,?,?)",
                                orderId,
                                actor,
                                order.sellerId(),
                                rating,
                                content,
                                now, conditionMatched);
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

  // 卖家对买家独立评分，和该订单中买家对商品的评价分别保存。
  public void rateBuyer(AccessSubject subject, long orderId, int rating) {
    if (rating < 1 || rating > 5) throw new BusinessException(422, "请给出1—5星评分。");
    database.transaction(connection -> {
      var order = OrderRepository.get(connection, orderId, true);
      long seller = subject.userId();
      OrderRepository.requireParticipant(order, seller);
      // 两个评价方向共享订单锁与权限码，具体方向由提交人身份判定。
      return new AuthorizedActionProxy<Void>(subject, Permission.FEEDBACK, AccessTarget.order(order), c -> {
        if (seller != order.sellerId()) throw new BusinessException(403, "买家评分由本订单的卖家填写。");
        if (order.status() != OrderStatus.COMPLETED)
          throw new BusinessException(409, "确认完成交易后，就可以留下评分。");
        // 回执丢失后重复提交同分沿用原结果，改分则按重复评价拒绝。
        try (var query = Sql.prepare(c, "SELECT rating FROM trade_buyer_feedback WHERE order_id=?", orderId);
            var row = query.executeQuery()) {
          if (row.next()) {
            if (row.getInt("rating") == rating) return null;
            throw new BusinessException(409, "这笔交易已经给买家评分。");
          }
        }
        Sql.update(c, "INSERT INTO trade_buyer_feedback(order_id,rating,created_at) VALUES(?,?,?)",
            orderId, rating, LocalDateTime.now(clock));
        return null;
      }, clock).run(connection);
    });
  }
}

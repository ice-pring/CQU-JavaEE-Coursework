package campusloop.application;

import campusloop.authorization.*;
import campusloop.domain.Listing;
import campusloop.domain.OrderRecord;
import campusloop.domain.OrderStatus;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.Database;
import campusloop.persistence.OrderRepository;
import campusloop.persistence.Sql;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;

// 下单与履约的事务入口；同一商品的命令统一先锁商品、再锁订单。
public final class OrderService {
  private final Database database;
  private final Clock clock;
  private final campusloop.reliability.NotificationEvents notifications;
  private final PickupCodes pickupCodes;

  public OrderService(Database database, Clock clock) {
    this(database, clock, new campusloop.reliability.NotificationEvents(database, clock));
  }

  public OrderService(
      Database database, Clock clock, campusloop.reliability.NotificationEvents notifications) {
    this(database, clock, notifications, new PickupCodes(database, clock));
  }

  public OrderService(Database database, Clock clock,
      campusloop.reliability.NotificationEvents notifications, PickupCodes pickupCodes) {
    this.database = database;
    this.clock = clock;
    this.notifications = notifications;
    this.pickupCodes = pickupCodes;
  }

  public long create(long actor, long listingId, int contentVersion, String key) {
    return create(AccessSubject.assigned(actor), listingId, contentVersion, key);
  }

  public long create(AccessSubject subject, long listingId, int contentVersion, String key) {
    return create(subject, listingId, contentVersion, key, DeliverySelection.pickup());
  }

  // 受理一笔预订：在商品锁内复核内容版本、交易资格和幂等结果。 订单、图集及地址快照、有效预订和通知事件共同提交。
  public long create(
      AccessSubject subject,
      long listingId,
      int contentVersion,
      String key,
      DeliverySelection delivery) {
    long actor = subject.userId();
    requireKey(key);
    String hash = Passwords.digest(listingId + ":" + contentVersion + ":" + delivery);
    long result =
        database.transaction(
            connection -> {
              var user = CatalogRepository.user(connection, actor);
              if (!user.enabled() || user.frozen())
                throw new BusinessException(403, "当前账号暂时无法发起新的交易。");
              AddressBook.lockOwner(connection, actor);
              Listing listing = CatalogRepository.get(connection, listingId, true);
              return new AuthorizedActionProxy<>(
                      subject,
                      Permission.ORDER_CREATE,
                      AccessTarget.orderDraft(actor, listing),
                      c -> {
                        // 在商品锁内复查幂等结果，使同键并行请求能看到先完成的那笔提交。
                        Long existing = replay(connection, actor, "create", key, hash);
                        if (existing != null) return existing;
                        if (listing.sellerId() == actor)
                          throw new BusinessException(409, "这是你发布的商品，可以在“我的发布”中管理。");
                        if (!listing.isAvailable())
                          throw new BusinessException(409, "这件商品的状态刚刚发生了变化，请查看最新详情。");
                        if (listing.contentVersion() != contentVersion)
                          throw new BusinessException(409, "商品内容已经更新，请重新确认后发起交易。");
                        if (delivery.courier()
                            ? !listing.isCourierSupported()
                            : !listing.isPickupSupported())
                          throw new BusinessException(422, "卖家暂未提供所选交易方式，请重新选择。");
                        var seller = CatalogRepository.user(connection, listing.sellerId());
                        if (!seller.enabled() || seller.frozen())
                          throw new BusinessException(409, "卖家当前暂停新增交易。");
                        LocalDateTime now = LocalDateTime.now(clock);
                        long order =
                            Sql.insert(
                                connection,
                                "INSERT INTO"
                                    + " trade_order(listing_id,buyer_id,seller_id,status,snapshot_title,snapshot_price,snapshot_condition,snapshot_defects,snapshot_image,snapshot_campus,snapshot_pickup,content_version,created_at,updated_at,accept_deadline,snapshot_model,snapshot_category,snapshot_description)"
                                    + " VALUES(?,?,?,'REQUESTED',?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                                listingId,
                                actor,
                                listing.sellerId(),
                                listing.title(),
                                listing.price(),
                                listing.condition(),
                                listing.defects(),
                                listing.image(),
                                listing.campus(),
                                listing.pickupPoint(),
                                listing.contentVersion(),
                                now,
                                now,
                                now.plus(OrderRecord.ACCEPTANCE_WINDOW),
                                listing.model(),
                                listing.category(),
                                listing.description());
                        // 下单复制收货地址和完整图集，后续修改地址簿或商品仍保留下单时的依据。
                        if (delivery.courier())
                          campusloop.persistence.FulfillmentStore.receiver(
                              connection, order, actor, delivery.addressId());
                        campusloop.persistence.GalleryStore.snapshot(
                            connection, order, listingId, listing.image());
                        Sql.update(
                            connection,
                            "INSERT INTO active_reservation(listing_id,order_id) VALUES(?,?)",
                            listingId,
                            order);
                        Sql.update(
                            connection,
                            "UPDATE listing SET status='RESERVED',row_version=row_version+1 WHERE"
                                + " id=?",
                            listingId);
                        long sourceEvent =
                            event(
                                connection,
                                order,
                                actor,
                                "create",
                                "买家发起交易",
                                "商品已为本订单预订，等待卖家接单。",
                                now);
                        notifications.append(
                            connection,
                            "ORDER_CREATED",
                            "ORDER",
                            order,
                            sourceEvent,
                            "有同学想接过你的闲置",
                            user.name() + "发起了“" + listing.title() + "”的交易，请查看订单并决定是否接单。",
                            now,
                            listing.sellerId());
                        remember(connection, actor, "create", key, hash, order);
                        return order;
                      },
                      clock)
                  .run(connection);
            });
    notifications.deliverSoon();
    return result;
  }

  public long act(long actor, long orderId, String action, int expectedVersion, String key) {
    return act(AccessSubject.assigned(actor), orderId, action, expectedVersion, key);
  }

  public long act(
      AccessSubject subject, long orderId, String action, int expectedVersion, String key) {
    return act(subject, orderId, action, expectedVersion, key, null);
  }

  // 页面提交所见版本，状态对象决定允许的迁移；事务同时更新订单、商品及通知。
  public long act(
      AccessSubject subject,
      long orderId,
      String action,
      int expectedVersion,
      String key,
      ShippingInput shipping) {
    return act(subject, orderId, action, expectedVersion, key, shipping, null);
  }

  public long act(AccessSubject subject, long orderId, String action, int expectedVersion,
      String key, ShippingInput shipping, String submittedCode) {
    return act(subject, orderId, action, expectedVersion, key, shipping, submittedCode, null);
  }

  public long act(AccessSubject subject, long orderId, String action, int expectedVersion,
      String key, ShippingInput shipping, String submittedCode, String cancellationReason) {
    long actor = subject.userId();
    Permission permission =
        switch (action) {
          case "accept" -> Permission.ORDER_ACCEPT;
          case "handover" -> Permission.ORDER_HANDOVER;
          case "confirm" -> Permission.ORDER_CONFIRM;
          case "cancel" -> Permission.ORDER_CANCEL;
          default -> throw new BusinessException(400, "订单操作无效。");
        };
    requireKey(key);
    // 取消使用有限的原因编码，省略时沿用既有取消流程和提交摘要。
    if (cancellationReason != null && (!"cancel".equals(action) || !java.util.Set.of(
        "PERSONAL_CHANGE", "SCHEDULING", "MUTUAL", "OTHER").contains(cancellationReason)))
      throw new BusinessException(422, "请选择有效的取消原因。");
    String code = PickupCodes.normalize(submittedCode);
    String hash = Passwords.digest(orderId + ":" + action + ":" + expectedVersion + ":" + shipping
        + (code.isEmpty() ? "" : ":" + code)
        + (cancellationReason == null ? "" : ":reason=" + cancellationReason));
    long result =
        database.transaction(
            connection -> {
              var user = CatalogRepository.user(connection, actor);
              if (!user.enabled()) throw new BusinessException(403, "当前账号已停用。");
              AddressBook.lockOwner(connection, actor);
              // 先读商品编号，再按商品、订单的顺序加锁；超时回收沿用这一顺序。
              OrderRecord before = OrderRepository.get(connection, orderId, false);
              Listing listing = CatalogRepository.get(connection, before.listingId(), true);
              OrderRecord order = OrderRepository.get(connection, orderId, true);
              return new AuthorizedActionProxy<>(
                      subject,
                      permission,
                      AccessTarget.order(order),
                      c -> {
                        // 重试先返回原回执，因为第一次交付成功后，原页面版本也会过期。
                        Long existing = replay(connection, actor, action, key, hash);
                        if (existing != null) return existing;
                        if (order.overdue(LocalDateTime.now(clock)))
                          throw new BusinessException(409, "订单已超过接单时限，正在自动关闭，请稍后查看最新状态。");
                        // 取消与发货竞争时，晚拿到锁的请求先看到新版本，再决定是否准许写入。
                        if (order.rowVersion() != expectedVersion)
                          throw new BusinessException(409, "订单进度已经更新，请查看最新状态后继续。");
                        OrderStatus next =
                            order
                                .status()
                                .next(action, actor == order.buyerId(), actor == order.sellerId());
                        if (next == null)
                          throw new BusinessException(409, "当前阶段无法执行此操作，请查看订单的下一步提示。");
                        LocalDateTime now = LocalDateTime.now(clock);
                        // 快递单在交付时固定寄件信息和运单，履约资料与状态一起提交。
                        if ("handover".equals(action) && order.isCourier()) {
                          if (shipping == null)
                            throw new BusinessException(422, "请填写寄件地址、快递公司和运单号后确认发货。");
                          campusloop.persistence.FulfillmentStore.ship(
                              connection, orderId, actor, shipping, now);
                        } else if (shipping != null)
                          throw new BusinessException(422, "当前操作请按订单交易方式提交。");
                        if ("handover".equals(action) && !order.isCourier()) {
                          pickupCodes.consume(connection, order, code);
                          // 自提信用使用此处的核码时刻，和订单状态一起提交。
                          Sql.update(connection, "UPDATE trade_order SET pickup_handed_at=? WHERE id=?",
                              clock.instant().atOffset(java.time.ZoneOffset.UTC), orderId);
                        } else if (!code.isEmpty()) {
                          throw new BusinessException(422, "交接码用于校内自提交付。");
                        }
                        Sql.update(
                            connection,
                            "UPDATE trade_order SET status=?,row_version=row_version+1,updated_at=?"
                                + " WHERE id=?",
                            next.name(),
                            now,
                            orderId);
                        // 终态释放本订单的预订；成交标记已售出，取消后按卖家交易资格决定是否恢复在售。
                        if (next.isTerminal()) {
                          if (next == OrderStatus.CANCELLED) {
                            // 保存发起人供信用画像按买卖角色归因，与预订释放一起提交。
                            Sql.update(connection, "UPDATE trade_order SET cancelled_by=?,cancellation_reason=? WHERE id=?",
                                actor, cancellationReason, orderId);
                          }
                          Sql.update(
                              connection,
                              "DELETE FROM active_reservation WHERE listing_id=? AND order_id=?",
                              listing.id(),
                              orderId);
                          var seller = CatalogRepository.user(connection, order.sellerId());
                          String status =
                              next == OrderStatus.COMPLETED
                                  ? "SOLD"
                                  : seller.frozen() || !seller.enabled()
                                      ? "WITHDRAWN"
                                      : "AVAILABLE";
                          Sql.update(
                              connection,
                              "UPDATE listing SET status=?,row_version=row_version+1 WHERE id=?",
                              status,
                              listing.id());
                        }
                        String title =
                            switch (action) {
                              case "accept" -> "卖家已接单";
                              case "handover" -> order.isCourier() ? "卖家已发货" : "卖家已交付";
                              case "confirm" -> "买家确认完成";
                              default -> "交易已取消";
                            };
                        String description =
                            switch (action) {
                              case "accept" ->
                                  order.isCourier()
                                      ? "卖家将按订单收货地址寄出，请留意发货通知。"
                                      : "请双方确认交接安排，到约定地点当面检查商品。";
                              case "handover" ->
                                  order.isCourier()
                                      ? "寄件地址与运单信息已保存，请买家收到商品并检查后确认。"
                                      : "商品已完成线下交接，等待买家确认。";
                              case "confirm" -> "交易完成，商品标记为已售出。";
                              default -> switch (cancellationReason == null ? "" : cancellationReason) {
                                case "PERSONAL_CHANGE" -> "取消原因：发起方个人计划变更。";
                                case "SCHEDULING" -> "取消原因：时间或配送安排不合适。";
                                case "MUTUAL" -> "发起方选择了双方协商取消。";
                                case "OTHER" -> "取消原因：其他。";
                                default -> "本订单结束，商品按卖家当前交易资格恢复状态。";
                              };
                            };
                        long sourceEvent =
                            event(connection, orderId, actor, action, title, description, now);
                        notifications.append(
                            connection,
                            "ORDER_" + action.toUpperCase(java.util.Locale.ROOT),
                            "ORDER",
                            orderId,
                            sourceEvent,
                            title,
                            "“" + order.title() + "”的交易进度有了更新。" + description,
                            now,
                            actor == order.buyerId() ? order.sellerId() : order.buyerId());
                        remember(connection, actor, action, key, hash, orderId);
                        return orderId;
                      },
                      clock)
                  .run(connection);
            });
    notifications.deliverSoon();
    return result;
  }

  private static void requireKey(String key) {
    if (key == null || !key.matches("[a-zA-Z0-9-]{20,80}"))
      throw new BusinessException(400, "提交凭据已失效，请刷新页面后继续。");
  }

  // 相同提交键须携带相同业务摘要；一致时返回原结果，避免重复建立订单或履约记录。
  // 按操作者和动作查找提交回执，校验摘要后才复用已有订单。
  private static Long replay(
      Connection connection, long actor, String action, String key, String hash)
      throws SQLException {
    try (var statement =
            Sql.prepare(
                connection,
                "SELECT request_hash,order_id FROM request_result WHERE actor_id=? AND action=? AND"
                    + " request_key=?",
                actor,
                action,
                key);
        var rows = statement.executeQuery()) {
      if (!rows.next()) return null;
      if (!hash.equals(rows.getString(1)))
        throw new BusinessException(409, "同一提交凭据对应的内容已变化，请刷新页面后确认。");
      return rows.getLong(2);
    }
  }

  // 成功动作的回执与订单一起写入，客户端重试可以确认上次是否完成。
  private static void remember(
      Connection connection, long actor, String action, String key, String hash, long order)
      throws SQLException {
    try {
      Sql.update(
          connection,
          "INSERT INTO request_result VALUES(?,?,?,?,?)",
          actor,
          action,
          key,
          hash,
          order);
    } catch (SQLException error) {
      // 不同商品可并行写入；同一个凭据在两件商品间竞争时，唯一约束决定归属并回滚落败事务。
      if ("23505".equals(error.getSQLState()))
        throw new BusinessException(409, "这个提交凭据已用于另一笔操作，请刷新页面后确认。");
      throw error;
    }
  }

  static long event(
      Connection connection,
      long order,
      long actor,
      String action,
      String title,
      String description,
      LocalDateTime now)
      throws SQLException {
    return Sql.insert(
        connection,
        "INSERT INTO order_event(order_id,actor_id,action,label,description,created_at)"
            + " VALUES(?,?,?,?,?,?)",
        order,
        actor,
        action,
        title,
        description,
        now);
  }
}

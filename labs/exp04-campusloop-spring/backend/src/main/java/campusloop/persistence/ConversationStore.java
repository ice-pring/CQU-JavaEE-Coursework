package campusloop.persistence;

import campusloop.application.BusinessException;
import campusloop.authorization.*;
import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDateTime;

// 本人消息入口授权与会话参与关系分别核对，正文始终按固定参与人读取。
public final class ConversationStore {
  private ConversationStore() {}

  public record Authorization(PolicyState policy, AuthorizationEngine.Decision decision) {}

  public record ThreadRow(
      long id,
      long listing,
      long buyer,
      long seller,
      String title,
      String image,
      BigDecimal price,
      int contentVersion,
      String campus,
      LocalDateTime createdAt,
      LocalDateTime updatedAt,
      long lastSequence,
      long buyerRead,
      long sellerRead,
      long buyerDeleted,
      long sellerDeleted) {
    public boolean participant(long actor) {
      return actor == buyer || actor == seller;
    }

    public long counterpart(long actor) {
      return actor == buyer ? seller : buyer;
    }

    public long readSequence(long actor) {
      return actor == buyer ? buyerRead : sellerRead;
    }

    public long deletedSequence(long actor) {
      return actor == buyer ? buyerDeleted : sellerDeleted;
    }

    public long unreadAfter(long actor) {
      return Math.max(readSequence(actor), deletedSequence(actor));
    }

    public long counterpartRead(long actor) {
      return actor == buyer ? sellerRead : buyerRead;
    }
  }

  public record Source(
      long listing,
      long buyer,
      long seller,
      String title,
      String image,
      BigDecimal price,
      int contentVersion,
      String campus,
      boolean orderSource,
      long existing) {
    public long counterpart(long actor) {
      return actor == buyer ? seller : buyer;
    }
  }

  public static Authorization authorize(Connection c, AccessSubject subject, boolean writing)
      throws SQLException {
    var policy = PolicyState.actor(c, subject.userId());
    var user = policy.users().get(subject.userId());
    if (user == null) throw new BusinessException(401, "登录后就能查看商品咨询。");
    var target = AccessTarget.user(user);
    var read = AccessControl.require(policy, subject, Permission.CONVERSATION_READ, target);
    return new Authorization(
        policy,
        writing
            ? AccessControl.require(policy, subject, Permission.CONVERSATION_SEND, target)
            : read);
  }

  public static ThreadRow get(Connection c, long id, boolean lock) throws SQLException {
    try (var statement =
            Sql.prepare(
                c, "SELECT * FROM inquiry_thread WHERE id=?" + (lock ? " FOR UPDATE" : ""), id);
        var r = statement.executeQuery()) {
      if (!r.next()) throw new BusinessException(404, "这条商品咨询暂时找不到了。");
      return new ThreadRow(
          id,
          r.getLong("listing_id"),
          r.getLong("buyer_id"),
          r.getLong("seller_id"),
          r.getString("context_title"),
          r.getString("context_image"),
          r.getBigDecimal("context_price"),
          r.getInt("context_version"),
          r.getString("context_campus"),
          r.getObject("created_at", LocalDateTime.class),
          r.getObject("updated_at", LocalDateTime.class),
          r.getLong("last_sequence"),
          r.getLong("buyer_read_sequence"),
          r.getLong("seller_read_sequence"),
          r.getLong("buyer_deleted_sequence"),
          r.getLong("seller_deleted_sequence"));
    }
  }

  public static void participant(ThreadRow row, long actor) {
    if (!row.participant(actor)) throw new BusinessException(404, "这条商品咨询暂时找不到了。");
  }

  // 同一商品和买家对应已有会话，为再次咨询复用聊天历史。
  public static Long find(Connection c, long listing, long buyer) throws SQLException {
    try (var s =
            Sql.prepare(
                c,
                "SELECT id FROM inquiry_thread WHERE listing_id=? AND buyer_id=?",
                listing,
                buyer);
        var r = s.executeQuery()) {
      return r.next() ? r.getLong(1) : null;
    }
  }

  // 从商品或关联订单解析会话上下文，统一校验参与者关系。
  public static Source source(
      Connection c, AccessSubject subject, long id, boolean fromOrder, boolean lock)
      throws SQLException {
    long actor = subject.userId();
    Source source;
    if (fromOrder) {
      var order = OrderRepository.authorized(c, id, subject);
      OrderRepository.requireParticipant(order, actor);
      CatalogRepository.get(c, order.listingId(), lock);
      // 从订单发起咨询时沿用下单快照，即使商品随后修改也保留当时的语境。
      Long existing = find(c, order.listingId(), order.buyerId());
      source =
          new Source(
              order.listingId(),
              order.buyerId(),
              order.sellerId(),
              order.title(),
              order.image(),
              order.price(),
              order.contentVersion(),
              order.campus(),
              true,
              existing == null ? 0 : existing);
    } else {
      var listing = CatalogRepository.get(c, id, lock);
      if (listing.sellerId() == actor)
        throw new BusinessException(409, "这是你发布的商品，可在我的发布中管理；订单中可联系对应买家。");
      Long existing = find(c, id, actor);
      if (existing == null && !listing.isAvailable())
        throw new BusinessException(404, "这件商品当前未公开出售，可从已有咨询继续联系。");
      source =
          new Source(
              id,
              actor,
              listing.sellerId(),
              listing.title(),
              listing.image(),
              listing.price(),
              listing.contentVersion(),
              listing.campus(),
              false,
              existing == null ? 0 : existing);
    }
    if (source.existing() == 0 && !fromOrder) {
      var current = CatalogRepository.user(c, actor);
      var seller = CatalogRepository.user(c, source.seller());
      if (current.frozen() || !seller.enabled() || seller.frozen())
        throw new BusinessException(409, "当前暂停新建商品咨询，可继续处理已有会话与订单。");
    }
    return source;
  }
}

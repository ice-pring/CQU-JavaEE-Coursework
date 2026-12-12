package campusloop.authorization;

import campusloop.domain.Listing;
import campusloop.domain.OrderRecord;
import campusloop.domain.UserAccount;

// 目标带有范围判定所需的归属；订单校区使用下单快照，管理校区独立于个人校区。
public record AccessTarget(
    String kind, long id, long owner, long otherParty, String campus, long itemId, boolean entry) {
  public static AccessTarget entryPoint() {
    return new AccessTarget("ENTRY", 0, 0, 0, "", 0, true);
  }

  public static AccessTarget system() {
    return new AccessTarget("SYSTEM", 0, 0, 0, "", 0, false);
  }

  public static AccessTarget listing(Listing item) {
    return new AccessTarget(
        "LISTING", item.id(), item.sellerId(), 0, item.campus(), item.id(), false);
  }

  public static AccessTarget draft(long owner, String campus) {
    return new AccessTarget("LISTING", 0, owner, 0, campus, 0, false);
  }

  public static AccessTarget order(OrderRecord order) {
    return new AccessTarget(
        "ORDER",
        order.id(),
        order.buyerId(),
        order.sellerId(),
        order.campus(),
        order.listingId(),
        false);
  }

  public static AccessTarget orderDraft(long buyer, Listing item) {
    return new AccessTarget("ORDER", 0, buyer, item.sellerId(), item.campus(), item.id(), false);
  }

  public static AccessTarget user(UserAccount user) {
    return new AccessTarget("USER", user.id(), user.id(), 0, user.campus(), 0, false);
  }

  public String label() {
    return kind + (id == 0 ? "" : " #" + id);
  }
}

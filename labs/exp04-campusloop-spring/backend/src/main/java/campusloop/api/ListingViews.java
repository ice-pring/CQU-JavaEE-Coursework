package campusloop.api;

import campusloop.domain.Listing;
import java.util.List;
import java.util.Map;
import java.math.BigDecimal;
import java.util.stream.IntStream;

final class ListingViews {
  private ListingViews() {}

  // 列表只暴露卡片使用的字段，照片用受访问规则约束的接口路径读取。
  record Card(long id, String title, String category, String categoryLabel, String condition,
      String model, String wear, String price, String originalPrice, String campus, String pickupPoint,
      String delivery, long sellerProfile, String seller, String sellerInitial, String avatarColor, String published,
      String status, String statusLabel, String cover, boolean favorite) {
    static Card from(Listing item, boolean favorite) {
      return new Card(item.id(), item.title(), item.category(), item.getCategoryLabel(), item.condition(),
          item.model(), item.getWearSummary(), item.getPrice(), item.getOriginalPrice(), item.campus(),
          item.isPickupSupported() ? item.pickupPoint() : "", item.getDeliveryLabel(), item.sellerId(), item.sellerName(),
          item.getSellerInitial(), item.avatarColor(), item.getPublishedLabel(), item.status(), item.getStatusLabel(),
          photo(item.id(), 0), favorite);
    }
  }

  // 详情复用卡片字段，再补上图集、版本及可用的履约方式。
  record Detail(Card product, String description, String defects, String pickupPoint, String delivery,
      int contentVersion, int rowVersion, boolean own, List<String> photos, long sellerProfile,
      boolean pickupSupported, boolean courierSupported, String deliveryModes) {
    static Detail from(Listing item, int photoCount, long actor) {
      var photos = IntStream.range(0, photoCount).mapToObj(index -> photo(item.id(), index)).toList();
      return new Detail(Card.from(item, false), item.description(), item.defects(), item.pickupPoint(),
          item.getDeliveryLabel(), item.contentVersion(), item.rowVersion(), item.sellerId() == actor, photos,
          item.sellerId(), item.isPickupSupported(), item.isCourierSupported(), item.deliveryModes());
    }
  }

  record Score(String total, Map<String, BigDecimal> components, String explanation) {}
  record Page(List<Card> items, long total, int page, long pages, Map<Long, Score> scores) {
    Page(List<Card> items, long total, int page, long pages) {
      this(items, total, page, pages, Map.of());
    }
  }

  private static String photo(long id, int index) { return "/api/listings/" + id + "/photos/" + index; }
}

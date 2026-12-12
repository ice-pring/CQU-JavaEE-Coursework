package campusloop.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

// 商品内容与售卖状态分开版本化；订单只引用下单时的内容快照。
public record Listing(
    long id,
    String title,
    String category,
    String campus,
    String pickupPoint,
    BigDecimal price,
    BigDecimal originalPrice,
    String condition,
    String defects,
    String description,
    String image,
    long sellerId,
    String sellerName,
    String avatarColor,
    String status,
    LocalDateTime publishedAt,
    int contentVersion,
    int rowVersion,
    String deliveryModes,
    String model) {
  public String getModel() {
    return model;
  }

  // 卡片展示卖家说明的首个短句，完整信息仍由详情页呈现。
  // 成色和使用痕迹是不同字段，展示时可从已有的瑕疵描述取摘要。
  public String getWearSummary() {
    String summary = defects.strip().split("[，,。；;！？\\r\\n]", 2)[0].strip();
    return summary.isEmpty() ? defects.strip() : summary;
  }

  public boolean isPickupSupported() {
    return !"COURIER".equals(deliveryModes);
  }

  public boolean isCourierSupported() {
    return !"PICKUP".equals(deliveryModes);
  }

  public String getDeliveryModes() {
    return deliveryModes;
  }

  // 商品可同时提供两种交付方式，展示标签覆盖所有已开启选项。
  public String getDeliveryLabel() {
    return switch (deliveryModes) {
      case "BOTH" -> "校内自提 / 快递配送";
      case "COURIER" -> "快递配送";
      default -> "校内自提";
    };
  }

  public long getId() {
    return id;
  }

  public String getTitle() {
    return title;
  }

  public String getCategory() {
    return category;
  }

  public String getCategoryLabel() {
    return categoryLabel(category);
  }

  public static String categoryLabel(String category) {
    if (category == null) return "";
    return switch (category) {
      case "digital" -> "数码设备";
      case "books" -> "书籍文具";
      case "life" -> "生活用品";
      case "sports" -> "运动户外";
      default -> "其他好物";
    };
  }

  public String getCampus() {
    return campus;
  }

  public String getPickupPoint() {
    return pickupPoint;
  }

  public String getPrice() {
    return price.stripTrailingZeros().toPlainString();
  }

  public String getOriginalPrice() {
    return originalPrice.stripTrailingZeros().toPlainString();
  }

  public String getCondition() {
    return condition;
  }

  public String getDefects() {
    return defects;
  }

  public boolean isHasDefects() {
    return !defects.isBlank();
  }

  public String getDescription() {
    return description;
  }

  public String getImage() {
    return image;
  }

  public long getSellerId() {
    return sellerId;
  }

  public String getSellerName() {
    return sellerName;
  }

  public String getSellerInitial() {
    return sellerName.substring(0, sellerName.offsetByCodePoints(0, 1));
  }

  public String getAvatarColor() {
    return avatarColor;
  }

  public String getStatus() {
    return status;
  }

  public String getStatusLabel() {
    return switch (status) {
      case "AVAILABLE" -> "正在出售";
      case "RESERVED" -> "已被预订";
      case "SOLD" -> "已售出";
      case "PENDING_REVIEW" -> "待审核";
      case "DELETED" -> "已删除";
      default -> "已下架";
    };
  }

  public boolean isAvailable() {
    return "AVAILABLE".equals(status);
  }

  public String getPublishedLabel() {
    return publishedAt.format(DateTimeFormatter.ofPattern("MM月dd日"));
  }

  public int getContentVersion() {
    return contentVersion;
  }

  public int getRowVersion() {
    return rowVersion;
  }
}

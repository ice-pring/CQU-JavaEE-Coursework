package campusloop.domain;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

// 下单快照随订单保存，后续商品信息变化保持历史含义。
public record OrderRecord(
    long id,
    long listingId,
    long buyerId,
    long sellerId,
    OrderStatus status,
    String title,
    BigDecimal price,
    String condition,
    String defects,
    String image,
    String campus,
    String pickup,
    int contentVersion,
    LocalDateTime createdAt,
    LocalDateTime updatedAt,
    int rowVersion,
    LocalDateTime acceptDeadline,
    String deliveryMethod,
    String model,
    String category,
    String description) {
  public String getModel() {
    return model;
  }

  public boolean isCourier() {
    return "COURIER".equals(deliveryMethod);
  }

  public String getDeliveryMethod() {
    return deliveryMethod;
  }

  public String getDeliveryLabel() {
    return isCourier() ? "快递配送" : "校内自提";
  }

  // 相同交付阶段按快递和自提分别提示下一步，订单状态仍使用同一状态机。
  public String getStatusLabel() {
    if (status == OrderStatus.WAITING_HANDOVER) return isCourier() ? "等待卖家发货" : "等待见面交接";
    if (status == OrderStatus.WAITING_CONFIRMATION) return isCourier() ? "等待买家收货" : "等待买家确认";
    return status.getLabel();
  }

  public static final java.time.Duration ACCEPTANCE_WINDOW = java.time.Duration.ofMinutes(30);
  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

  public long getId() {
    return id;
  }

  public long getListingId() {
    return listingId;
  }

  public long getBuyerId() {
    return buyerId;
  }

  public long getSellerId() {
    return sellerId;
  }

  public OrderStatus getStatus() {
    return status;
  }

  public String getNumber() {
    return "CL-%06d".formatted(id);
  }

  public String getTitle() {
    return title;
  }

  public String getPrice() {
    return price.stripTrailingZeros().toPlainString();
  }

  public String getCondition() {
    return condition;
  }

  public String getDefects() {
    return defects;
  }

  public String getImage() {
    return image;
  }

  public String getCampus() {
    return campus;
  }

  public String getPickup() {
    return pickup;
  }

  public int getContentVersion() {
    return contentVersion;
  }

  public String getCreatedLabel() {
    return createdAt.format(TIME);
  }

  public String getUpdatedLabel() {
    return updatedAt.format(TIME);
  }

  public int getRowVersion() {
    return rowVersion;
  }

  public LocalDateTime deadline() {
    return acceptDeadline == null ? createdAt.plus(ACCEPTANCE_WINDOW) : acceptDeadline;
  }

  public String getDeadlineLabel() {
    return deadline().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
  }

  public boolean overdue(LocalDateTime now) {
    return status == OrderStatus.REQUESTED && !now.isBefore(deadline());
  }
}

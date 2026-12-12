package campusloop.domain.state;

import campusloop.domain.OrderStatus;

// 接单后等待实际交接，买家确认入口在卖家交付后开放。
public final class HandoverState implements OrderState {
  public static final HandoverState INSTANCE = new HandoverState();

  private HandoverState() {}

  @Override
  public OrderStatus next(String action, boolean buyer, boolean seller) {
    return switch (action) {
      case "handover" -> seller ? OrderStatus.WAITING_CONFIRMATION : null;
      case "cancel" -> buyer || seller ? OrderStatus.CANCELLED : null;
      default -> null;
    };
  }
}

package campusloop.domain.state;

import campusloop.domain.OrderStatus;

// 等待接单时卖家可承接，双方均可撤销本次预约。
public final class RequestedState implements OrderState {
  public static final RequestedState INSTANCE = new RequestedState();

  private RequestedState() {}

  @Override
  public OrderStatus next(String action, boolean buyer, boolean seller) {
    return switch (action) {
      case "accept" -> seller ? OrderStatus.WAITING_HANDOVER : null;
      case "cancel" -> buyer || seller ? OrderStatus.CANCELLED : null;
      default -> null;
    };
  }
}

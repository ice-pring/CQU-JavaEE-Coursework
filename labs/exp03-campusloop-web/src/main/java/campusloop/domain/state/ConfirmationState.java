package campusloop.domain.state;

import campusloop.domain.OrderStatus;

// 交付后由买家核实收货，防止卖家自行完成交易。
public final class ConfirmationState implements OrderState {
  public static final ConfirmationState INSTANCE = new ConfirmationState();

  private ConfirmationState() {}

  @Override
  public OrderStatus next(String action, boolean buyer, boolean seller) {
    return "confirm".equals(action) && buyer ? OrderStatus.COMPLETED : null;
  }
}

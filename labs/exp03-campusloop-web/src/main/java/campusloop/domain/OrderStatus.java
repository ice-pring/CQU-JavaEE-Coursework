package campusloop.domain;

import campusloop.domain.state.*;

// 交易动作同时受当前状态和买卖方身份约束，终态保留历史。
public enum OrderStatus {
  REQUESTED("等待卖家接单", 0, RequestedState.INSTANCE),
  WAITING_HANDOVER("等待线下交接", 1, HandoverState.INSTANCE),
  WAITING_CONFIRMATION("等待买家确认", 2, ConfirmationState.INSTANCE),
  COMPLETED("交易已完成", 3, TerminalState.INSTANCE),
  CANCELLED("交易已取消", -1, TerminalState.INSTANCE),
  EXPIRED("超时未接单，交易已关闭", -1, TerminalState.INSTANCE);

  private final String label;
  private final int step;
  private final OrderState state;

  OrderStatus(String label, int step, OrderState state) {
    this.label = label;
    this.step = step;
    this.state = state;
  }

  public String getLabel() {
    return label;
  }

  public int getStep() {
    return step;
  }

  public boolean isTerminal() {
    return this == COMPLETED || this == CANCELLED || this == EXPIRED;
  }

  public OrderStatus next(String action, boolean buyer, boolean seller) {
    return state.next(action, buyer, seller);
  }
}

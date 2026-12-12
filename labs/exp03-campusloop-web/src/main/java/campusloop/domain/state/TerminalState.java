package campusloop.domain.state;

import campusloop.domain.OrderStatus;

// 完成、取消与超时共享关闭行为，各自保留业务状态及历史。
public final class TerminalState implements OrderState {
  public static final TerminalState INSTANCE = new TerminalState();

  private TerminalState() {}

  @Override
  public OrderStatus next(String action, boolean buyer, boolean seller) {
    return null;
  }
}

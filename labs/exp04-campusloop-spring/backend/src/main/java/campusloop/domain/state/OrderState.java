package campusloop.domain.state;

import campusloop.domain.OrderStatus;

// 当前阶段负责受理动作；事务、截止时间和动态权限仍由应用服务统一控制。
public sealed interface OrderState
    permits RequestedState, HandoverState, ConfirmationState, TerminalState {
  OrderStatus next(String action, boolean buyer, boolean seller);
}

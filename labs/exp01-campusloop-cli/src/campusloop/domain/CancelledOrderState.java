package campusloop.domain;

import java.util.Optional;

/** 取消终态：不可恢复；再次交易需要创建新订单。 */
final class CancelledOrderState implements OrderState {
    @Override public OrderStatus status() { return OrderStatus.CANCELLED; }
    @Override public Optional<OrderStatus> next(OrderAction action) { return Optional.empty(); }
}

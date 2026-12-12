package campusloop.domain;

import java.util.Optional;

/** 成交终态：保留记录，拒绝全部生命周期动作。 */
final class CompletedOrderState implements OrderState {
    @Override public OrderStatus status() { return OrderStatus.COMPLETED; }
    @Override public Optional<OrderStatus> next(OrderAction action) { return Optional.empty(); }
}

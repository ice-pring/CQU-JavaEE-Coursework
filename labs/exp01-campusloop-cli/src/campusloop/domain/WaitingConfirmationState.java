package campusloop.domain;

import java.util.Optional;

/** 已交付：仅受理买家确认，不能退回取消分支。 */
final class WaitingConfirmationState implements OrderState {
    @Override public OrderStatus status() { return OrderStatus.WAITING_CONFIRMATION; }

    @Override public Optional<OrderStatus> next(OrderAction action) {
        return action == OrderAction.CONFIRM ? Optional.of(OrderStatus.COMPLETED) : Optional.empty();
    }
}

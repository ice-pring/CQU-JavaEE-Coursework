package campusloop.domain;

import java.util.Optional;

/** 已接单：可以交付或取消，预约超时已不适用。 */
final class WaitingHandoverState implements OrderState {
    @Override public OrderStatus status() { return OrderStatus.WAITING_HANDOVER; }

    @Override public Optional<OrderStatus> next(OrderAction action) {
        return switch (action) {
            case HANDOVER -> Optional.of(OrderStatus.WAITING_CONFIRMATION);
            case CANCEL -> Optional.of(OrderStatus.CANCELLED);
            default -> Optional.empty();
        };
    }
}

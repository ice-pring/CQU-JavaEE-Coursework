package campusloop.domain;

import java.util.Optional;

/** 等待接单：受理接单、取消和系统超时；不受理交付或确认。 */
final class RequestedOrderState implements OrderState {
    @Override public OrderStatus status() { return OrderStatus.REQUESTED; }

    @Override public Optional<OrderStatus> next(OrderAction action) {
        return switch (action) {
            case ACCEPT -> Optional.of(OrderStatus.WAITING_HANDOVER);
            case CANCEL, EXPIRE -> Optional.of(OrderStatus.CANCELLED);
            default -> Optional.empty();
        };
    }
}

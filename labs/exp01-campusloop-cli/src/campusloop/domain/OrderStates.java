package campusloop.domain;

import java.util.Map;
import java.util.Objects;

/** 无状态对象的共享注册表；共享对象没有可变订单字段。 */
public final class OrderStates {
    private static final Map<OrderStatus, OrderState> STATES = Map.of(
            OrderStatus.REQUESTED, new RequestedOrderState(),
            OrderStatus.WAITING_HANDOVER, new WaitingHandoverState(),
            OrderStatus.WAITING_CONFIRMATION, new WaitingConfirmationState(),
            OrderStatus.COMPLETED, new CompletedOrderState(),
            OrderStatus.CANCELLED, new CancelledOrderState());

    private OrderStates() { }

    public static OrderState forStatus(OrderStatus status) {
        return STATES.get(Objects.requireNonNull(status, "订单状态不能为空"));
    }
}

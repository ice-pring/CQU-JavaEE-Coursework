package campusloop.domain;

import java.util.Set;

/**
 * 订单状态与允许的状态迁移（见 PLAN 5.2）。
 *
 * <pre>
 * 买家下单   [*]                 -> REQUESTED
 * 卖家接单   REQUESTED           -> WAITING_HANDOVER
 * 卖家交付   WAITING_HANDOVER    -> WAITING_CONFIRMATION
 * 买家确认   WAITING_CONFIRMATION -> COMPLETED（终态）
 * 取消/拒绝  REQUESTED / WAITING_HANDOVER -> CANCELLED（终态）
 * </pre>
 *
 * <p>交付之后不能取消：{@code WAITING_CONFIRMATION} 没有通往 CANCELLED 的迁移。
 * 终态不可回退，历史不允许物理删除。
 */
public enum OrderStatus {

    REQUESTED("等待卖家接单"),
    WAITING_HANDOVER("等待交付"),
    WAITING_CONFIRMATION("等待买家确认"),
    COMPLETED("已完成"),
    CANCELLED("已取消");

    private final String label;

    OrderStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** 已完成或已取消。终态不允许再迁移，也不允许恢复。 */
    public boolean isTerminal() {
        return this == COMPLETED || this == CANCELLED;
    }

    /** 未终结状态，仍然占用商品：REQUESTED、WAITING_HANDOVER、WAITING_CONFIRMATION。 */
    public boolean isOpen() {
        return !isTerminal();
    }

    public boolean canTransitionTo(OrderStatus target) {
        return allowedTargets().contains(target);
    }

    public Set<OrderStatus> allowedTargets() {
        return OrderStates.forStatus(this).allowedTargets();
    }

}

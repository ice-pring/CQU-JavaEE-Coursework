package campusloop.domain;

/**
 * 订单取消或释放的原因。
 *
 * <p>不同角色只能使用与自己匹配的原因：买家只能用 {@link #BUYER_CANCEL}，
 * 卖家接单前拒绝用 {@link #SELLER_REJECT}，接单后取消用 {@link #SELLER_CANCEL}。
 * {@link #EXPIRED} 是**系统动作**：等待接单的订单超过预约时限后由入口清理释放，交易双方不能主动使用它
 * （见 PLAN 9 的可选超时说明）。
 */
public enum OrderCancelReason {

    BUYER_CANCEL("买家取消"),
    SELLER_REJECT("卖家拒绝接单"),
    SELLER_CANCEL("卖家取消"),
    EXPIRED("预约超时释放");

    private final String label;

    OrderCancelReason(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** 该原因是否只能由买家使用。 */
    public boolean isBuyerSide() {
        return this == BUYER_CANCEL;
    }

    /** 该原因是否只能由系统使用（交易双方不能主动发起）。 */
    public boolean isSystemSide() {
        return this == EXPIRED;
    }
}

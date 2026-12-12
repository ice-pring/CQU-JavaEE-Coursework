package campusloop.domain;

/**
 * 账号状态。
 *
 * <p>冻结的语义固定为「禁止新增交易，允许既有订单履约」：禁止发布、改价、重新上架和新下单；
 * 允许查询、既有订单接单、交付、确认、交付前取消及成交后的首次评价（见 PLAN 3.2）。
 */
public enum AccountStatus {

    ACTIVE("正常"),
    FROZEN("已冻结");

    private final String label;

    AccountStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public boolean isFrozen() {
        return this == FROZEN;
    }
}

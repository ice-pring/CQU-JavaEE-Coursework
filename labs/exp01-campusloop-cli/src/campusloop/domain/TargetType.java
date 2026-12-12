package campusloop.domain;

/**
 * 审计事件的目标类型。
 *
 * <p>用户冻结与评价隐藏等动作也必须能定位被操作的用户或评价，因此事件同时保存目标类型与目标 ID。
 */
public enum TargetType {

    USER("用户"),
    LISTING("商品"),
    ORDER("订单"),
    REVIEW("评价");

    private final String label;

    TargetType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}

package campusloop.domain;

/**
 * 账号能力。
 *
 * <p>能力决定账号可以参与交易的哪一侧：校园用户同时具备 {@link #BUYER} 与 {@link #SELLER}，
 * 管理员只有 {@link #ADMIN}，不参与普通交易。买卖模式切换只改变菜单显示，不会改变这里的能力集合；
 * 真正的授权仍然由服务层校验（见 PLAN 3.2）。
 */
public enum Capability {

    BUYER("买家"),
    SELLER("卖家"),
    ADMIN("管理员");

    private final String label;

    Capability(String label) {
        this.label = label;
    }

    /** 中文显示名，仅用于界面展示。 */
    public String label() {
        return label;
    }
}

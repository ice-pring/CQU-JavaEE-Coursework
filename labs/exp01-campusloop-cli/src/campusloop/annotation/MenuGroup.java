package campusloop.annotation;

/**
 * 菜单分组。
 *
 * <p>同一分组内的菜单项由 {@code @MenuAction} 的 order 决定显示顺序，并检查编号重复。
 */
public enum MenuGroup {

    GUEST("未登录"),
    MEMBER("校园用户"),
    ADMIN("管理员控制台");

    private final String label;

    MenuGroup(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}

package campusloop.domain;

/**
 * 评价可见性。
 *
 * <p>管理员隐藏违规评价时只改变可见性，原文保留，可见评价统计重新计算。
 */
public enum ReviewVisibility {

    VISIBLE("可见"),
    HIDDEN("已隐藏");

    private final String label;

    ReviewVisibility(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}

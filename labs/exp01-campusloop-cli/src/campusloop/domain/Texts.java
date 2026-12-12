package campusloop.domain;

/**
 * 文本字段的统一清洗与长度约束。
 *
 * <p>所有面向用户的文本都先去两端空白再校验长度，避免「看起来为空」或超长内容进入领域对象。
 * 长度上限集中在这里，方便报告说明与后续调整。
 */
public final class Texts {

    /** 业务主键长度上限（U001、L012、O003 之类）。 */
    public static final int ID_MAX = 16;
    /** 登录名长度上限。 */
    public static final int USERNAME_MAX = 20;
    /** 显示名长度上限。 */
    public static final int DISPLAY_NAME_MAX = 20;
    /** 商品标题长度上限。 */
    public static final int TITLE_MAX = 40;
    /** 商品类别长度上限。 */
    public static final int CATEGORY_MAX = 20;
    /** 缺陷说明长度上限。 */
    public static final int DEFECT_MAX = 200;
    /** 交接地点长度上限。 */
    public static final int PICKUP_MAX = 40;
    /** 评价内容长度上限。 */
    public static final int REVIEW_MAX = 200;
    /** 取消说明、隐藏评价等原因文本长度上限。 */
    public static final int REASON_MAX = 100;

    private Texts() {
    }

    /**
     * 去两端空白后要求非空，并校验长度。
     *
     * @param value     原始文本，可为 null
     * @param fieldName 字段中文名，用于报错信息
     * @param maxLength 长度上限
     * @return 去空白后的文本
     * @throws IllegalArgumentException 去空白后为空或超长
     */
    public static String requireNonBlank(String value, String fieldName, int maxLength) {
        String trimmed = optionalTrimmed(value, fieldName, maxLength);
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(fieldName + "不能为空");
        }
        return trimmed;
    }

    /**
     * 去两端空白并校验长度，允许结果为空字符串。
     *
     * @param value     原始文本，可为 null（视为空字符串）
     * @param fieldName 字段中文名
     * @param maxLength 长度上限
     * @return 去空白后的文本，永不为 null
     * @throws IllegalArgumentException 超长
     */
    public static String optionalTrimmed(String value, String fieldName, int maxLength) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(fieldName + "长度不能超过 " + maxLength + " 个字符");
        }
        return trimmed;
    }
}

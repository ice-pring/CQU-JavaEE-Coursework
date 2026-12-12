package campusloop.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 金额规则的唯一落点：解析、范围、精度与显示。
 *
 * <p>价格一律使用 {@link BigDecimal} 保存，从字符串构造，不用 {@code double}。
 * 规则：必须大于 0、不超过 {@link #MAX_PRICE} 元、最多两位小数；超出精度明确拒绝而不是悄悄舍入。
 * 比较金额必须用 {@link BigDecimal#compareTo(BigDecimal)}（{@link #compare}），显示统一两位小数。
 */
public final class MoneyRules {

    /** 价格上限：99999.99 元。 */
    public static final BigDecimal MAX_PRICE = new BigDecimal("99999.99");

    /** 价格的固定小数位。 */
    public static final int SCALE = 2;

    /** 显示阶段的舍入方式。当前规则下金额不会真的产生舍入，仅作为兜底。 */
    public static final RoundingMode DISPLAY_ROUNDING = RoundingMode.HALF_UP;

    private MoneyRules() {
    }

    /**
     * 从用户输入的字符串构造价格。
     *
     * @param raw 原始输入，例如 "100"、"99.5"
     * @return 规范为两位小数的价格
     * @throws IllegalArgumentException 为空、非数字、非正数、超两位小数或超过上限
     */
    public static BigDecimal requirePrice(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IllegalArgumentException("价格不能为空");
        }
        BigDecimal parsed;
        try {
            parsed = new BigDecimal(raw.trim());
        } catch (NumberFormatException error) {
            throw new IllegalArgumentException("价格必须是数字，例如 100 或 99.50");
        }
        return requirePrice(parsed);
    }

    /**
     * 校验并用两位小数规范化一个价格。
     *
     * @throws IllegalArgumentException 为 null、非正数、超两位小数或超过上限
     */
    public static BigDecimal requirePrice(BigDecimal value) {
        if (value == null) {
            throw new IllegalArgumentException("价格不能为空");
        }
        if (value.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("价格必须大于 0");
        }
        if (value.scale() > SCALE) {
            throw new IllegalArgumentException("价格最多保留两位小数");
        }
        if (value.compareTo(MAX_PRICE) > 0) {
            throw new IllegalArgumentException("价格不能超过 " + format(MAX_PRICE) + " 元");
        }
        return value.setScale(SCALE, DISPLAY_ROUNDING);
    }

    /** 统一两位小数的显示文本，不含货币符号。 */
    public static String format(BigDecimal value) {
        if (value == null) {
            throw new IllegalArgumentException("价格不能为空");
        }
        return value.setScale(SCALE, DISPLAY_ROUNDING).toPlainString();
    }

    /** 金额比较，禁止用 equals 或 double 直接比大小。 */
    public static int compare(BigDecimal left, BigDecimal right) {
        return left.compareTo(right);
    }
}

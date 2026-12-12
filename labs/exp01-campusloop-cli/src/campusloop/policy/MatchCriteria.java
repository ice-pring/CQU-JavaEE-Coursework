package campusloop.policy;

import campusloop.domain.ConditionGrade;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * 打分使用的用户偏好（纯值对象，不含任何存储或界面依赖）。
 *
 * <p>字段用 {@link Optional} 表达「用户没有输入这一项」，因为「没有输入」和「输入了 0」语义不同：
 * 前者会去掉对应分项并重新归一化权重，后者是非法输入（预算必须大于 0）。
 */
public record MatchCriteria(Optional<BigDecimal> budget,
                            Optional<String> category,
                            Optional<String> keyword,
                            Optional<ConditionGrade> minimumCondition,
                            boolean excludeKnownDefects,
                            Optional<String> preferredPickupPoint) {

    /** 没有任何偏好：只按成色分排序。 */
    public static MatchCriteria empty() {
        return new MatchCriteria(Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), false, Optional.empty());
    }

    /** 用可空的原始值构造，null 与空串都表示「不限」。 */
    public static MatchCriteria of(BigDecimal budget,
                                   String category,
                                   String keyword,
                                   ConditionGrade minimumCondition,
                                   boolean excludeKnownDefects,
                                   String preferredPickupPoint) {
        return new MatchCriteria(
                Optional.ofNullable(budget),
                optionalText(category),
                optionalText(keyword),
                Optional.ofNullable(minimumCondition),
                excludeKnownDefects,
                optionalText(preferredPickupPoint));
    }

    /** 是否输入了预算，决定价格项是否参与打分。 */
    public boolean hasBudget() {
        return budget.isPresent();
    }

    /** 是否输入了地点偏好，决定地点项是否参与打分。 */
    public boolean hasPreferredPickupPoint() {
        return preferredPickupPoint.isPresent();
    }

    private static Optional<String> optionalText(String value) {
        if (value == null || value.trim().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(value.trim());
    }
}

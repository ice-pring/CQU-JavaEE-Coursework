package campusloop.service.dto;

import campusloop.domain.ConditionGrade;

/**
 * 匹配查询的原始输入（界面收集到什么就传什么，解析与校验由服务层负责）。
 *
 * <p>{@code budgetText} 是用户原样输入的字符串，服务层用金额规则解析：
 * 为空表示不限预算，非法或非正数会被拒绝。
 */
public record MatchQuery(String categoryText,
                         String budgetText,
                         String keywordText,
                         ConditionGrade minimumCondition,
                         boolean excludeKnownDefects,
                         String preferredPickupPointText) {

    /** 不做任何限制：只按成色分排序。 */
    public static MatchQuery none() {
        return builder().build();
    }

    /** 建造者逐项表达可选条件；原始文本仍由服务层统一解析与校验。 */
    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String category;
        private String budget;
        private String keyword;
        private ConditionGrade minimum;
        private boolean excludeDefects;
        private String pickupPoint;

        private Builder() { }

        public Builder category(String value) { category = value; return this; }
        public Builder budget(String value) { budget = value; return this; }
        public Builder keyword(String value) { keyword = value; return this; }
        public Builder minimumCondition(ConditionGrade value) { minimum = value; return this; }
        public Builder excludeKnownDefects(boolean value) { excludeDefects = value; return this; }
        public Builder preferredPickupPoint(String value) { pickupPoint = value; return this; }

        /** 每次创建独立不可变查询；后续修改 builder 不会影响已构建结果。 */
        public MatchQuery build() {
            return new MatchQuery(category, budget, keyword, minimum, excludeDefects, pickupPoint);
        }
    }
}

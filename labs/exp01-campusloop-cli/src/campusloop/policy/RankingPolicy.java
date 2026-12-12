package campusloop.policy;

import java.util.List;

/**
 * 匹配排序策略（策略模式：同一份查询输入可以切换不同的排序偏好）。
 *
 * <p>每个实现只提供三个权重；分项分数与总分归一化的算法集中在 {@link MatchScorer}，
 * 成色到分数的映射集中在 {@code ConditionGrade}，因此「计算精度、权重与成色映射」各有一个唯一来源。
 *
 * <p>权重之和不一定是 100：未输入的偏好会被去掉，总分按**有效分项权重之和**重新归一化。
 */
public interface RankingPolicy {

    /** 稳定标识，用于命令行输入与测试。 */
    String id();

    /** 中文显示名。 */
    String label();

    /** 该策略下某个分项的权重。 */
    int weight(ScoreComponent component);

    /**
     * 某个分项本次是否参与打分。
     *
     * <p>成色项始终有效（因此有效权重之和永远大于 0，分母不会为 0）；
     * 价格项要求用户输入了预算，地点项要求用户输入了偏好地点。
     */
    default boolean participates(ScoreComponent component, MatchCriteria criteria) {
        return switch (component) {
            case PRICE -> criteria.hasBudget();
            case CONDITION -> true;
            case LOCATION -> criteria.hasPreferredPickupPoint();
        };
    }

    /** 全部策略，顺序即菜单顺序。 */
    static List<RankingPolicy> all() {
        return RankingPolicyFactory.available();
    }

    /** 按标识查找策略，找不到时抛出 {@link IllegalArgumentException}（由服务层转换为输入错误）。 */
    static RankingPolicy byId(String id) {
        return RankingPolicyFactory.create(id);
    }
}

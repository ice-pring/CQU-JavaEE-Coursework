package campusloop.policy;

import java.util.List;
import java.util.Locale;

/** 简单工厂：集中创建和选择无状态排序策略；不是 GoF 工厂方法模式。 */
public final class RankingPolicyFactory {
    private static final List<RankingPolicy> POLICIES = List.of(
            new BudgetFirstPolicy(), new ConditionFirstPolicy(), new LocationFirstPolicy());

    private RankingPolicyFactory() { }

    public static List<RankingPolicy> available() {
        return POLICIES;
    }

    public static RankingPolicy create(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("必须指定匹配策略");
        }
        String normalized = id.trim().toLowerCase(Locale.ROOT);
        return POLICIES.stream().filter(policy -> policy.id().equalsIgnoreCase(normalized))
                .findFirst().orElseThrow(() -> new IllegalArgumentException(
                        "未知的匹配策略：" + id + "（可用："
                                + String.join("、", POLICIES.stream().map(RankingPolicy::id).toList()) + "）"));
    }
}

package campusloop.matching;

import java.util.List;
import java.util.Locale;

// 匹配策略的简单工厂，维护稳定标识到无状态策略实现的映射。
public final class RankingPolicyFactory {
  private static final List<RankingPolicy> POLICIES =
      List.of(new BudgetFirstPolicy(), new ConditionFirstPolicy(), new LocationFirstPolicy());

  private RankingPolicyFactory() {}

  public static List<RankingPolicy> available() {
    return POLICIES;
  }

  public static RankingPolicy create(String id) {
    if (id == null || id.isBlank()) {
      throw new IllegalArgumentException("必须指定匹配策略");
    }
    String normalized = id.trim().toLowerCase(Locale.ROOT);
    return POLICIES.stream()
        .filter(policy -> policy.id().equalsIgnoreCase(normalized))
        .findFirst()
        .orElseThrow(
            () ->
                new IllegalArgumentException(
                    "未知的匹配策略："
                        + id
                        + "（可用："
                        + String.join("、", POLICIES.stream().map(RankingPolicy::id).toList())
                        + "）"));
  }
}

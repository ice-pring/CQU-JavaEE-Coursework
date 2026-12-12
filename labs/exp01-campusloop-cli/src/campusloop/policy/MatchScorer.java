package campusloop.policy;

import campusloop.domain.Listing;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * 打分算法的唯一落点。
 *
 * <p>规则（PLAN 6.1）：
 * <ul>
 *   <li>价格分 P = max(0, min(1, (B - price) / B))：提供正预算 B 时，预算范围内越便宜分越高；</li>
 *   <li>成色分 C：近新 1.0、良好 0.8、可用 0.6（人为约定的映射，唯一的来源是
 *       {@link campusloop.domain.ConditionGrade#score()}）；</li>
 *   <li>地点分 L：与用户选定交接地点相同为 1，否则为 0，**不代表实际距离**；</li>
 *   <li>总分 = 100 × Σ(w × 分项分) / Σ(有效分项权重)，缺省偏好被去掉后按有效权重重新归一化。</li>
 * </ul>
 *
 * <p>中间计算统一使用 {@link #PRECISION}，只在展示时四舍五入到 1 位小数。
 * 这个分数只是用户偏好排序规则，不是成交概率、商品真实性判断，也不是机器学习结果。
 */
public final class MatchScorer {

    /** 总分的基准值。 */
    public static final BigDecimal BASE = new BigDecimal("100");

    /** 中间计算精度：12 位有效数字，保证排序不受展示舍入影响。 */
    public static final MathContext PRECISION = new MathContext(12, RoundingMode.HALF_UP);

    /** 展示精度：1 位小数。 */
    public static final int DISPLAY_SCALE = 1;

    private MatchScorer() {
    }

    /**
     * 按策略给一件商品打分。
     *
     * @throws IllegalArgumentException 预算不为正数（预算为 0 或负数必须由调用方拒绝）
     */
    public static MatchScore score(Listing listing, MatchCriteria criteria, RankingPolicy policy) {
        Objects.requireNonNull(listing, "商品不能为空");
        Objects.requireNonNull(criteria, "查询条件不能为空");
        Objects.requireNonNull(policy, "匹配策略不能为空");

        Map<ScoreComponent, BigDecimal> rawScores = new EnumMap<>(ScoreComponent.class);
        rawScores.put(ScoreComponent.CONDITION, listing.condition().score());
        criteria.budget().ifPresent(budget -> rawScores.put(ScoreComponent.PRICE, priceScore(listing.price(), budget)));
        criteria.preferredPickupPoint().ifPresent(
                point -> rawScores.put(ScoreComponent.LOCATION, locationScore(listing.pickupPoint(), point)));

        int weightSum = 0;
        BigDecimal weightedSum = BigDecimal.ZERO;
        for (Map.Entry<ScoreComponent, BigDecimal> entry : rawScores.entrySet()) {
            if (!policy.participates(entry.getKey(), criteria)) {
                continue;
            }
            int weight = policy.weight(entry.getKey());
            weightSum += weight;
            weightedSum = weightedSum.add(BigDecimal.valueOf(weight).multiply(entry.getValue()));
        }
        if (weightSum <= 0) {
            throw new IllegalStateException("有效权重之和为 0，无法计算匹配分数");
        }

        BigDecimal divisor = BigDecimal.valueOf(weightSum);
        Map<ScoreComponent, BigDecimal> contributions = new EnumMap<>(ScoreComponent.class);
        for (Map.Entry<ScoreComponent, BigDecimal> entry : rawScores.entrySet()) {
            if (!policy.participates(entry.getKey(), criteria)) {
                continue;
            }
            BigDecimal weight = BigDecimal.valueOf(policy.weight(entry.getKey()));
            contributions.put(entry.getKey(),
                    BASE.multiply(weight).multiply(entry.getValue()).divide(divisor, PRECISION));
        }
        BigDecimal total = BASE.multiply(weightedSum).divide(divisor, PRECISION);
        return new MatchScore(rawScores, contributions, total, weightSum);
    }

    /**
     * 价格分：预算范围内越便宜分越高。
     *
     * @throws IllegalArgumentException 预算不为正数
     */
    public static BigDecimal priceScore(BigDecimal price, BigDecimal budget) {
        Objects.requireNonNull(price, "价格不能为空");
        Objects.requireNonNull(budget, "预算不能为空");
        if (budget.signum() <= 0) {
            throw new IllegalArgumentException("价格必须大于 0");
        }
        BigDecimal raw = budget.subtract(price).divide(budget, PRECISION);
        if (raw.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        if (raw.compareTo(BigDecimal.ONE) > 0) {
            return BigDecimal.ONE;
        }
        return raw;
    }

    /** 地点分：与选定交接地点相同得 1，否则得 0。 */
    public static BigDecimal locationScore(String pickupPoint, String preferredPickupPoint) {
        Objects.requireNonNull(pickupPoint, "交接地点不能为空");
        Objects.requireNonNull(preferredPickupPoint, "偏好地点不能为空");
        return pickupPoint.equalsIgnoreCase(preferredPickupPoint.trim()) ? BigDecimal.ONE : BigDecimal.ZERO;
    }

    /** 展示格式：1 位小数。 */
    public static String format(BigDecimal value) {
        return value.setScale(DISPLAY_SCALE, RoundingMode.HALF_UP).toPlainString();
    }
}

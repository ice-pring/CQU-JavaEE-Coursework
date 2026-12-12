package campusloop.policy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 一次打分的完整结果：各分项原始分、各分项贡献、总分与有效权重之和。
 *
 * <p>总分与贡献都用**未展示舍入**的值保存（展示时才四舍五入到 1 位小数），
 * 因此排序不会被显示精度影响。贡献按分项权重归一化，求和等于总分。
 */
public record MatchScore(Map<ScoreComponent, BigDecimal> rawScores,
                         Map<ScoreComponent, BigDecimal> contributions,
                         BigDecimal total,
                         int effectiveWeightSum) {

    public MatchScore {
        Objects.requireNonNull(rawScores, "分项分数不能为空");
        Objects.requireNonNull(contributions, "分项贡献不能为空");
        Objects.requireNonNull(total, "总分不能为空");
        if (effectiveWeightSum <= 0) {
            throw new IllegalArgumentException("有效权重之和必须为正数");
        }
        rawScores = Map.copyOf(rawScores);
        contributions = Map.copyOf(contributions);
    }

    /** 某个分项的原始分；未参与打分时返回空。 */
    public Optional<BigDecimal> rawScore(ScoreComponent component) {
        return Optional.ofNullable(rawScores.get(component));
    }

    /** 某个分项的贡献；未参与打分时返回空。 */
    public Optional<BigDecimal> contribution(ScoreComponent component) {
        return Optional.ofNullable(contributions.get(component));
    }

    /** 展示用总分（1 位小数）。 */
    public String totalText() {
        return MatchScorer.format(total);
    }

    /**
     * 展示用分项贡献，例如 {@code 价格30.0 + 成色20.0 + 地点15.0}。
     *
     * <p>展示总分先四舍五入，各分项先向下保留一位，再按余数从大到小分配 0.1，
     * 同余数按分项枚举顺序处理。这样等号两侧严格相加一致，也不会把舍入差额扣成负贡献。
     * 原始贡献与排序分数不受展示分配影响。
     */
    public String breakdownText() {
        Map<ScoreComponent, BigDecimal> displayed = displayContributions();
        StringBuilder builder = new StringBuilder();
        for (ScoreComponent component : ScoreComponent.values()) {
            BigDecimal value = displayed.get(component);
            if (value == null) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append(" + ");
            }
            builder.append(component.label()).append(MatchScorer.format(value));
        }
        return builder.length() == 0 ? "（无有效分项）" : builder.toString();
    }

    private Map<ScoreComponent, BigDecimal> displayContributions() {
        Map<ScoreComponent, BigDecimal> displayed = new EnumMap<>(ScoreComponent.class);
        BigDecimal floorSum = BigDecimal.ZERO;
        for (Map.Entry<ScoreComponent, BigDecimal> entry : contributions.entrySet()) {
            BigDecimal floor = entry.getValue().setScale(MatchScorer.DISPLAY_SCALE, RoundingMode.DOWN);
            displayed.put(entry.getKey(), floor);
            floorSum = floorSum.add(floor);
        }
        BigDecimal displayedTotal = total.setScale(MatchScorer.DISPLAY_SCALE, RoundingMode.HALF_UP);
        int increments = displayedTotal.subtract(floorSum).movePointRight(MatchScorer.DISPLAY_SCALE).intValueExact();
        List<ScoreComponent> byRemainder = new ArrayList<>(displayed.keySet());
        byRemainder.sort(Comparator.<ScoreComponent, BigDecimal>comparing(
                        component -> contributions.get(component).subtract(displayed.get(component)),
                        Comparator.reverseOrder())
                .thenComparing(Comparator.naturalOrder()));
        BigDecimal unit = BigDecimal.ONE.movePointLeft(MatchScorer.DISPLAY_SCALE);
        for (int index = 0; index < increments; index++) {
            ScoreComponent component = byRemainder.get(index);
            displayed.put(component, displayed.get(component).add(unit));
        }
        return displayed;
    }

    /**
     * 可解释的一行结果。
     *
     * <p>示例：{@code L003 总分65.0 = 价格30.0 + 成色20.0 + 地点15.0}
     */
    public String describe(String listingId) {
        return listingId + " 总分" + totalText() + " = " + breakdownText();
    }
}

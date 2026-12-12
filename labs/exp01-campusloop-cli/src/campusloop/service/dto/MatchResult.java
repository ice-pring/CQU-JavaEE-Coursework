package campusloop.service.dto;

import java.math.BigDecimal;

/**
 * 一条匹配结果：商品 + 使用的策略 + 总分与分项贡献。
 *
 * <p>{@code total} 是未舍入的总分（供排序与断言），{@code totalText} 与 {@code breakdownText}
 * 是展示文本，两者都由 {@code MatchScorer} 统一格式化。
 */
public record MatchResult(ListingView listing,
                          String policyLabel,
                          BigDecimal total,
                          String totalText,
                          String breakdownText,
                          int effectiveWeightSum) {

    /**
     * 界面列表用的一行结果。
     *
     * <p>包含商品编号与标题、总分与分项贡献，以及**缺陷声明**（PLAN 6.1 要求结果显示缺陷声明）。
     * 只保留「总分 = 分项贡献」这一段的紧凑格式由
     * {@code MatchScore.describe(String)} 提供，两者都来自同一份分数。
     */
    public String scoreLine() {
        return listing.id() + " " + listing.title()
                + "｜总分" + totalText + " = " + breakdownText
                + "｜" + listing.defectDisclosure();
    }
}

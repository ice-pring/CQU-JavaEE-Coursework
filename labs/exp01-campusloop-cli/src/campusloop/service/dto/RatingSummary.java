package campusloop.service.dto;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 卖家评分汇总，只统计**可见**评价。
 *
 * <p>没有可见评价时数量为 0，平均分显示为「暂无评价」，不使用 0 分或任何猜测值代替。
 */
public record RatingSummary(String sellerId, int visibleCount, BigDecimal average) {

    public static RatingSummary empty(String sellerId) {
        return new RatingSummary(sellerId, 0, null);
    }

    public static RatingSummary of(String sellerId, int count, BigDecimal average) {
        return new RatingSummary(sellerId, count, count == 0 || average == null
                ? null
                : average.setScale(1, RoundingMode.HALF_UP));
    }

    public String averageText() {
        return average == null ? "暂无评价" : average.toPlainString();
    }

    public String describe() {
        return visibleCount == 0
                ? "暂无评价（0 条可见评价）"
                : averageText() + " 分（" + visibleCount + " 条可见评价）";
    }
}

package campusloop.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * 下单瞬间固定下来的商品声明（不可变）。
 *
 * <p>用 {@code record} 表达不可变性：字段全部 final，没有 setter，构造时完成校验。
 * 旧订单永远展示这份快照，不随后来的改价、改描述或状态变化而改变（见 PLAN 4、6.2）。
 *
 * @param listingId         商品 ID
 * @param listingVersion    下单时的商品内容版本
 * @param sellerId          卖家 ID
 * @param buyerId           买家 ID
 * @param title             下单时的标题
 * @param category          下单时的类别
 * @param price             下单时的价格（两位小数）
 * @param condition         下单时的成色
 * @param hasDefect         下单时是否声明存在已知缺陷
 * @param defectDescription 下单时的缺陷描述（无缺陷时为空字符串）
 * @param pickupPoint       下单时的交接地点
 * @param capturedAt        快照生成时间
 */
public record ListingSnapshot(
        String listingId,
        int listingVersion,
        String sellerId,
        String buyerId,
        String title,
        String category,
        BigDecimal price,
        ConditionGrade condition,
        boolean hasDefect,
        String defectDescription,
        String pickupPoint,
        Instant capturedAt) {

    public ListingSnapshot {
        listingId = Texts.requireNonBlank(listingId, "商品ID", Texts.ID_MAX);
        sellerId = Texts.requireNonBlank(sellerId, "卖家ID", Texts.ID_MAX);
        buyerId = Texts.requireNonBlank(buyerId, "买家ID", Texts.ID_MAX);
        title = Texts.requireNonBlank(title, "标题", Texts.TITLE_MAX);
        category = Texts.requireNonBlank(category, "类别", Texts.CATEGORY_MAX);
        price = MoneyRules.requirePrice(price);
        Objects.requireNonNull(condition, "成色不能为空");
        defectDescription = Texts.optionalTrimmed(defectDescription, "缺陷说明", Texts.DEFECT_MAX);
        pickupPoint = Texts.requireNonBlank(pickupPoint, "交接地点", Texts.PICKUP_MAX);
        Objects.requireNonNull(capturedAt, "快照时间不能为空");
        if (listingVersion <= 0) {
            throw new IllegalArgumentException("商品内容版本必须为正数");
        }
        if (sellerId.equals(buyerId)) {
            throw new IllegalArgumentException("买家不能购买自己的商品");
        }
    }

    /**
     * 从商品当前内容生成快照。
     *
     * @param listing 被下单的商品
     * @param buyerId 买家 ID
     * @param now     业务时间（来自注入的 Clock）
     */
    public static ListingSnapshot capture(Listing listing, String buyerId, Instant now) {
        Objects.requireNonNull(listing, "商品不能为空");
        return new ListingSnapshot(
                listing.id(),
                listing.version(),
                listing.sellerId(),
                buyerId,
                listing.title(),
                listing.category(),
                listing.price(),
                listing.condition(),
                listing.hasDefect(),
                listing.defectDescription(),
                listing.pickupPoint(),
                now);
    }

    /** 面向下单摘要的缺陷声明文案。 */
    public String defectDisclosure() {
        return hasDefect ? defectDescription : "卖家声明无已知缺陷";
    }
}

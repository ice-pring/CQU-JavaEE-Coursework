package campusloop.service.dto;

import campusloop.domain.Listing;
import campusloop.domain.ListingStatus;
import campusloop.domain.MoneyRules;

/** 商品详情的只读展示对象。状态以枚举给出，界面不要用中文字符串做逻辑判断。 */
public record ListingView(String id,
                          String sellerId,
                          String sellerName,
                          String title,
                          String category,
                          String priceText,
                          String conditionLabel,
                          boolean hasDefect,
                          String defectDisclosure,
                          String pickupPoint,
                          ListingStatus status,
                          int version) {

    public static ListingView of(Listing listing, String sellerName) {
        return new ListingView(
                listing.id(),
                listing.sellerId(),
                sellerName,
                listing.title(),
                listing.category(),
                MoneyRules.format(listing.price()),
                listing.condition().label(),
                listing.hasDefect(),
                listing.defectDisclosure(),
                listing.pickupPoint(),
                listing.status(),
                listing.version());
    }

    public String statusLabel() {
        return status.label();
    }

    /** 是否处于可下单状态。 */
    public boolean purchasable() {
        return status == ListingStatus.AVAILABLE;
    }

    /** 一行摘要，用于列表与下单确认。 */
    public String oneLineSummary() {
        return priceText + " 元｜成色 " + conditionLabel + "｜交接 " + pickupPoint + "｜" + defectDisclosure;
    }
}

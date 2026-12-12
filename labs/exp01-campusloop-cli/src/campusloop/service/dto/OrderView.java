package campusloop.service.dto;

import campusloop.domain.ListingSnapshot;
import campusloop.domain.MoneyRules;
import campusloop.domain.Order;
import campusloop.domain.OrderStatus;

/** 订单的只读展示对象。快照字段来自下单瞬间，不随后续改价变化。 */
public record OrderView(String id,
                        String buyerId,
                        String buyerName,
                        String sellerId,
                        String sellerName,
                        String listingId,
                        OrderStatus status,
                        int listingVersion,
                        String snapshotTitle,
                        String snapshotPriceText,
                        String snapshotConditionLabel,
                        String snapshotDefectDisclosure,
                        String snapshotPickupPoint,
                        String createdAtText,
                        String expireAtText,
                        String cancelReasonText,
                        String cancelDetail) {

    public static OrderView of(Order order, String buyerName, String sellerName) {
        ListingSnapshot snapshot = order.snapshot();
        return new OrderView(
                order.id(),
                order.buyerId(),
                buyerName,
                order.sellerId(),
                sellerName,
                order.listingId(),
                order.status(),
                snapshot.listingVersion(),
                snapshot.title(),
                MoneyRules.format(snapshot.price()),
                snapshot.condition().label(),
                snapshot.defectDisclosure(),
                snapshot.pickupPoint(),
                TimeText.format(order.createdAt()),
                TimeText.format(order.expireAt()),
                order.cancelReason().map(reason -> reason.label()).orElse("—"),
                order.cancelDetail());
    }

    public String statusLabel() {
        return status.label();
    }

    /** 下单时固定的声明摘要，用于历史查看。 */
    public String snapshotSummary() {
        return snapshotTitle + "｜" + snapshotPriceText + " 元｜成色 " + snapshotConditionLabel
                + "｜交接 " + snapshotPickupPoint + "｜" + snapshotDefectDisclosure
                + "｜内容版本 v" + listingVersion;
    }
}

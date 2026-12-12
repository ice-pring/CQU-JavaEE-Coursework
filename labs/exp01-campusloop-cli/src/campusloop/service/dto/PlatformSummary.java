package campusloop.service.dto;

import java.util.List;

/**
 * 平台统计。成交数量与金额从**已完成订单及其快照**计算；评价数量区分可见与全部。
 *
 * <p>没有成交时金额显示 0.00，不做任何估算或推测。
 */
public record PlatformSummary(int users,
                              int frozenUsers,
                              int listings,
                              int pendingReviewListings,
                              int availableListings,
                              int reservedListings,
                              int soldListings,
                              int withdrawnListings,
                              int orders,
                              int completedOrders,
                              int cancelledOrders,
                              String completedAmountText,
                              int reviews,
                              int visibleReviews,
                              int events) {

    public List<String> lines() {
        return List.of(
                "用户：" + users + "（其中冻结 " + frozenUsers + "）",
                "商品：" + listings + "（待审核 " + pendingReviewListings + "，可售 " + availableListings
                        + "，已预订 " + reservedListings + "，已售 " + soldListings
                        + "，已下架 " + withdrawnListings + "）",
                "订单：" + orders + "（已完成 " + completedOrders + "，已取消 " + cancelledOrders + "）",
                "成交金额：" + completedAmountText + " 元（按完成订单的快照价格求和）",
                "评价：" + reviews + "（可见 " + visibleReviews + "）",
                "业务记录：本次运行共 " + events + " 条");
    }
}

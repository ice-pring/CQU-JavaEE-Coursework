package campusloop.ui;

import campusloop.domain.OrderStatus;
import campusloop.service.dto.OrderView;

/** 按实际订单状态与当前查看者生成说明；只读展示，不代替服务层的权限与迁移校验。 */
public final class OrderProgress {

    private OrderProgress() {
    }

    /** 已取消订单不虚构之前经过哪些步骤，也不将取消表示为完成。 */
    public static int reachedStage(OrderStatus status) {
        return switch (status) {
            case REQUESTED -> 0;
            case WAITING_HANDOVER -> 1;
            case WAITING_CONFIRMATION -> 2;
            case COMPLETED -> 3;
            case CANCELLED -> -1;
        };
    }

    public static String nextStep(OrderView order, String viewerId) {
        boolean buyer = order.buyerId().equals(viewerId);
        boolean seller = order.sellerId().equals(viewerId);
        return switch (order.status()) {
            case REQUESTED -> seller ? "核对商品与交接安排后接单；也可拒绝本次预约。"
                    : buyer ? "等待卖家接单；交付前可取消订单。" : "等待卖家处理预约。";
            case WAITING_HANDOVER -> seller ? "完成线下交接后，再标记已交付。"
                    : buyer ? "与卖家线下交接，等待卖家标记已交付。" : "等待卖家完成交接并标记交付。";
            case WAITING_CONFIRMATION -> buyer ? "验收后确认完成；确认后可以评价本次交易。"
                    : seller ? "等待买家验收并确认完成。" : "等待买家确认完成。";
            case COMPLETED -> "交易已完成，成交信息以本单快照为准。";
            case CANCELLED -> "本单已终止，原始快照保留；商品是否可售请查看当前状态。";
        };
    }
}

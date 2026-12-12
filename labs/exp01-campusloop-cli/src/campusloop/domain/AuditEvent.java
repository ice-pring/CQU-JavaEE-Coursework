package campusloop.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * 业务时间线事件（不可变，追加保存）。
 *
 * <p>用 {@code record} 表达「追加后不可修改」：构成事件的所有字段都是 final，构造时完成校验。
 * 事件记录具体动作、目标、前后状态与原因，用于订单时间线、管理员一致性检查和演示取证。
 *
 * <p>边界声明：事件只保存在本次运行的内存中，不提供持久化、防篡改或司法证据能力。
 *
 * @param sequence       全局递增序号，用于确定同时间事件的先后顺序
 * @param time           业务时间（来自注入的 Clock）
 * @param actorId        操作者账号 ID，系统动作记 {@link #SYSTEM_ACTOR}
 * @param action         动作类型
 * @param targetType     目标类型
 * @param targetId       目标 ID（用户/商品/订单/评价）
 * @param listingId      关联商品 ID，可为 null
 * @param orderId        关联订单 ID，可为 null
 * @param fromState      变更前状态的中文名，可为 null
 * @param toState        变更后状态的中文名，可为 null
 * @param reason         原因说明，可为 null
 * @param listingVersion 关联商品的内容版本，无关联时为 0
 */
public record AuditEvent(
        long sequence,
        Instant time,
        String actorId,
        AuditAction action,
        TargetType targetType,
        String targetId,
        String listingId,
        String orderId,
        String fromState,
        String toState,
        String reason,
        int listingVersion) {

    /** 没有具体操作者时使用的占位 ID。 */
    public static final String SYSTEM_ACTOR = "SYSTEM";

    public AuditEvent {
        if (sequence <= 0) {
            throw new IllegalArgumentException("事件序号必须为正数");
        }
        Objects.requireNonNull(time, "事件时间不能为空");
        actorId = actorId == null || actorId.isBlank() ? SYSTEM_ACTOR : actorId;
        Objects.requireNonNull(action, "事件动作不能为空");
        Objects.requireNonNull(targetType, "事件目标类型不能为空");
        targetId = Texts.requireNonBlank(targetId, "事件目标ID", Texts.ID_MAX);
        listingId = blankToNull(listingId);
        orderId = blankToNull(orderId);
        fromState = blankToNull(fromState);
        toState = blankToNull(toState);
        reason = blankToNull(reason);
        if (listingVersion < 0) {
            throw new IllegalArgumentException("商品内容版本不能为负数");
        }
    }

    /** 账号类事件：冻结、解冻、注册。 */
    public static AuditEvent forUser(long sequence, Instant time, String actorId, AuditAction action,
                                     String userId, String fromState, String toState, String reason) {
        return new AuditEvent(sequence, time, actorId, action, TargetType.USER, userId,
                null, null, fromState, toState, reason, 0);
    }

    /** 商品类事件：发布、编辑、审核、下架、重新提交。 */
    public static AuditEvent forListing(long sequence, Instant time, String actorId, AuditAction action,
                                        String listingId, String fromState, String toState,
                                        String reason, int listingVersion) {
        return new AuditEvent(sequence, time, actorId, action, TargetType.LISTING, listingId,
                listingId, null, fromState, toState, reason, listingVersion);
    }

    /** 订单类事件：下单、接单、拒绝、交付、确认、取消。 */
    public static AuditEvent forOrder(long sequence, Instant time, String actorId, AuditAction action,
                                      String orderId, String listingId, String fromState,
                                      String toState, String reason, int listingVersion) {
        return new AuditEvent(sequence, time, actorId, action, TargetType.ORDER, orderId,
                listingId, orderId, fromState, toState, reason, listingVersion);
    }

    /** 评价类事件：提交评价、隐藏评价。 */
    public static AuditEvent forReview(long sequence, Instant time, String actorId, AuditAction action,
                                       String reviewId, String orderId, String fromState,
                                       String toState, String reason) {
        return new AuditEvent(sequence, time, actorId, action, TargetType.REVIEW, reviewId,
                null, orderId, fromState, toState, reason, 0);
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}

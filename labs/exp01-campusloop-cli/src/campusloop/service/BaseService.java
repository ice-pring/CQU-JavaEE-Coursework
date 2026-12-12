package campusloop.service;

import campusloop.domain.AuditAction;
import campusloop.domain.Capability;
import campusloop.domain.Listing;
import campusloop.domain.Order;
import campusloop.domain.Review;
import campusloop.domain.TargetType;
import campusloop.domain.User;
import campusloop.repository.DataStore;
import campusloop.repository.WorkCopy;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * 服务层公共基类：统一身份与权限校验、异常转换、审计事件记录与提交。
 *
 * <p>权限判断全部在这里集中实现，业务服务不能省掉它：菜单是否显示、调用方自己声明的角色都不算授权。
 * 会话由 {@link AuthenticatedSession} 表达，且只有服务包内部能签发，因此不存在「调用方传入一个管理员角色」的入口。
 */
abstract class BaseService {

    protected final DataStore store;
    protected final Clock clock;

    protected BaseService(DataStore store, Clock clock) {
        this.store = Objects.requireNonNull(store, "存储不能为空");
        this.clock = Objects.requireNonNull(clock, "时钟不能为空");
    }

    /** 当前业务时间，全部来自注入的 Clock。 */
    protected Instant now() {
        return clock.instant();
    }

    // ------------------------------------------------------------------
    // 身份与权限
    // ------------------------------------------------------------------

    /** 只读路径：从主存储读取当前登录账号。 */
    protected User requireActor(AuthenticatedSession session) {
        if (session == null) {
            throw new AuthorizationException("请先登录后再操作");
        }
        if (!session.isIssuedBy(store)) {
            throw new AuthorizationException("会话不属于当前应用，请重新登录");
        }
        return store.users().findById(session.userId())
                .orElseThrow(() -> new AuthorizationException("当前账号已不存在，请重新登录"));
    }

    /** 写入路径：从工作副本读取当前登录账号，保证读取到的就是本次要修改的那一份。 */
    protected User requireActor(WorkCopy work, AuthenticatedSession session) {
        if (session == null) {
            throw new AuthorizationException("请先登录后再操作");
        }
        if (!session.isIssuedBy(store)) {
            throw new AuthorizationException("会话不属于当前应用，请重新登录");
        }
        return work.user(session.userId())
                .orElseThrow(() -> new AuthorizationException("当前账号已不存在，请重新登录"));
    }

    /** 需要管理员能力（只读查询用）。 */
    protected User requireAdmin(AuthenticatedSession session, String actionLabel) {
        User actor = requireActor(session);
        if (!actor.hasCapability(Capability.ADMIN)) {
            throw new AuthorizationException("只有管理员可以" + actionLabel);
        }
        return actor;
    }

    /** 需要管理员能力（写入路径用）。 */
    protected User requireAdmin(WorkCopy work, AuthenticatedSession session, String actionLabel) {
        User actor = requireActor(work, session);
        if (!actor.hasCapability(Capability.ADMIN)) {
            throw new AuthorizationException("只有管理员可以" + actionLabel);
        }
        return actor;
    }

    /**
     * 需要指定能力且账号处于正常状态。
     *
     * <p>用于「新增交易」类操作：发布、编辑、重新提交审核、下单。账号冻结时这些操作一律拒绝。
     */
    protected User requireActiveActor(WorkCopy work, AuthenticatedSession session,
                                      Capability capability, String actionLabel) {
        User actor = requireActor(work, session);
        if (!actor.hasCapability(capability)) {
            throw new AuthorizationException("当前账号无权" + actionLabel);
        }
        if (actor.isFrozen()) {
            throw new AuthorizationException("账号已冻结，无法" + actionLabel
                    + "（冻结只禁止新增交易，既有订单仍可履约）");
        }
        return actor;
    }

    /** 校验操作者确实是资源的所属人。 */
    protected void requireSameUser(String ownerId, String actorId, String message) {
        if (!ownerId.equals(actorId)) {
            throw new AuthorizationException(message);
        }
    }

    // ------------------------------------------------------------------
    // 目标读取
    // ------------------------------------------------------------------

    protected User readUser(String userId) {
        return store.users().findById(userId)
                .orElseThrow(() -> new NotFoundException("用户 " + userId + " 不存在"));
    }

    protected Listing readListing(String listingId) {
        return store.listings().findById(listingId)
                .orElseThrow(() -> new NotFoundException("商品 " + listingId + " 不存在"));
    }

    protected Order readOrder(String orderId) {
        return store.orders().findById(orderId)
                .orElseThrow(() -> new NotFoundException("订单 " + orderId + " 不存在"));
    }

    protected User requireUser(WorkCopy work, String userId) {
        return work.user(userId).orElseThrow(() -> new NotFoundException("用户 " + userId + " 不存在"));
    }

    protected Listing requireListing(WorkCopy work, String listingId) {
        return work.listing(listingId).orElseThrow(() -> new NotFoundException("商品 " + listingId + " 不存在"));
    }

    protected Order requireOrder(WorkCopy work, String orderId) {
        return work.order(orderId).orElseThrow(() -> new NotFoundException("订单 " + orderId + " 不存在"));
    }

    protected Review requireReview(WorkCopy work, String reviewId) {
        return work.review(reviewId).orElseThrow(() -> new NotFoundException("评价 " + reviewId + " 不存在"));
    }

    /** 卖家显示名，用于展示对象；卖家被移除时给出明确占位，不抛异常。 */
    protected String displayNameOf(String userId) {
        return store.users().findById(userId).map(User::displayName).orElse("未知用户");
    }

    protected boolean isFrozen(String userId) {
        return store.users().findById(userId).map(User::isFrozen).orElse(true);
    }

    // ------------------------------------------------------------------
    // 领域异常 -> 服务异常
    // ------------------------------------------------------------------

    /** 值对象的输入校验：{@link IllegalArgumentException} 转换为 {@link ValidationException}。 */
    protected static <T> T validateInput(Supplier<T> supplier) {
        try {
            return supplier.get();
        } catch (IllegalArgumentException error) {
            throw new ValidationException(error.getMessage());
        }
    }

    /**
     * 执行一次领域变更：状态不允许转换为 {@link BusinessRuleException}，参数非法转换为 {@link ValidationException}。
     *
     * <p>因为变更发生在工作副本上，抛异常时主存储不受影响，不会出现半次状态变更。
     */
    protected static void applyRule(Runnable action) {
        try {
            action.run();
        } catch (IllegalStateException error) {
            throw new BusinessRuleException(error.getMessage());
        } catch (IllegalArgumentException error) {
            throw new ValidationException(error.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // 审计事件
    // ------------------------------------------------------------------

    protected void recordListingEvent(WorkCopy work, String actorId, AuditAction action, Listing listing,
                                      String fromState, String toState, String reason) {
        work.appendEvent(now(), actorId, action, TargetType.LISTING, listing.id(), listing.id(), null,
                fromState, toState, reason, listing.version());
    }

    protected void recordOrderEvent(WorkCopy work, String actorId, AuditAction action, Order order,
                                    String fromState, String toState, String reason) {
        work.appendEvent(now(), actorId, action, TargetType.ORDER, order.id(), order.listingId(), order.id(),
                fromState, toState, reason, order.snapshot().listingVersion());
    }

    protected void recordUserEvent(WorkCopy work, String actorId, AuditAction action, User user,
                                   String fromState, String toState, String reason) {
        work.appendEvent(now(), actorId, action, TargetType.USER, user.id(), null, null,
                fromState, toState, reason, 0);
    }

    protected void recordReviewEvent(WorkCopy work, String actorId, AuditAction action, Review review,
                                     String fromState, String toState, String reason) {
        work.appendEvent(now(), actorId, action, TargetType.REVIEW, review.id(), null, review.orderId(),
                fromState, toState, reason, 0);
    }

    /** 提交工作副本：商品、订单、评价、事件与统计一次生效。 */
    protected void commit(WorkCopy work) {
        store.commit(work);
    }
}

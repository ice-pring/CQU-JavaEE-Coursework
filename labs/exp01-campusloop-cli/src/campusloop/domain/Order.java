package campusloop.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * 订单。买家、卖家与商品 ID 在创建后固定；快照不可变；终态不可恢复。
 *
 * <p>所有时间来自注入的 {@code Clock}，保存为 {@link Instant}，显示时再按 Asia/Shanghai 转换。
 * 每个迁移方法都要求传入业务时间，且必须在状态合法时才会写入时间字段与状态，避免半次更新。
 */
public final class Order implements Identifiable {

    private final String id;
    private final String buyerId;
    private final String sellerId;
    private final String listingId;
    private final ListingSnapshot snapshot;
    private final Instant createdAt;
    private final Instant expireAt;

    private OrderState state;
    private Instant acceptedAt;
    private Instant handoverAt;
    private Instant completedAt;
    private Instant cancelledAt;
    private String cancelActorId;
    private OrderCancelReason cancelReason;
    private String cancelDetail;

    private Order(String id, String buyerId, String sellerId, ListingSnapshot snapshot,
                  Instant createdAt, Instant expireAt) {
        this.id = Texts.requireNonBlank(id, "订单ID", Texts.ID_MAX);
        this.buyerId = Texts.requireNonBlank(buyerId, "买家ID", Texts.ID_MAX);
        this.sellerId = Texts.requireNonBlank(sellerId, "卖家ID", Texts.ID_MAX);
        this.snapshot = Objects.requireNonNull(snapshot, "订单快照不能为空");
        this.listingId = snapshot.listingId();
        this.createdAt = Objects.requireNonNull(createdAt, "创建时间不能为空");
        this.expireAt = Objects.requireNonNull(expireAt, "预约截止时间不能为空");
        if (expireAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("预约截止时间不能早于创建时间");
        }
        this.state = OrderStates.forStatus(OrderStatus.REQUESTED);
    }

    /**
     * 创建订单：初始状态 {@code REQUESTED}。
     *
     * <p>会校验订单买卖双方与快照一致、买家不同于卖家，保证「订单卖家等于商品所属人」。
     * 这段校验是本地约束检查，真实的下单编排（占用商品、写事件、一次提交）在服务层完成。
     *
     * @param createdAt 下单时间（来自注入的 Clock）
     * @param expireAt  预约截止时间，到达该时刻仍未接单的订单会被入口清理释放（{@code now >= expireAt}）
     * @throws IllegalArgumentException 买卖双方相同、与快照中的 ID 不一致、或截止时间早于创建时间
     */
    public static Order create(String id, String buyerId, String sellerId, ListingSnapshot snapshot,
                               Instant createdAt, Instant expireAt) {
        Objects.requireNonNull(snapshot, "订单快照不能为空");
        String normalizedBuyer = Texts.requireNonBlank(buyerId, "买家ID", Texts.ID_MAX);
        String normalizedSeller = Texts.requireNonBlank(sellerId, "卖家ID", Texts.ID_MAX);
        if (normalizedBuyer.equals(normalizedSeller)) {
            throw new IllegalArgumentException("买家不能购买自己的商品");
        }
        if (!snapshot.buyerId().equals(normalizedBuyer)) {
            throw new IllegalArgumentException("订单买家与快照买家不一致");
        }
        if (!snapshot.sellerId().equals(normalizedSeller)) {
            throw new IllegalArgumentException("订单卖家与快照卖家不一致");
        }
        return new Order(id, normalizedBuyer, normalizedSeller, snapshot, createdAt, expireAt);
    }

    @Override
    public String id() {
        return id;
    }

    public String buyerId() {
        return buyerId;
    }

    public String sellerId() {
        return sellerId;
    }

    public String listingId() {
        return listingId;
    }

    /** 下单时固定的商品声明，永不变更。 */
    public ListingSnapshot snapshot() {
        return snapshot;
    }

    public OrderStatus status() {
        return state.status();
    }

    public Instant createdAt() {
        return createdAt;
    }

    /** 预约截止时间：到达该时刻仍未接单的订单会被入口清理释放。 */
    public Instant expireAt() {
        return expireAt;
    }

    /**
     * 在给定时刻是否已经超过预约时限。
     *
     * <p>截止条件明确为 {@code now >= expireAt}，且只对等待接单的订单成立：
     * 卖家一旦接单，订单就不再受预约时限约束。
     */
    public boolean isExpiredAt(Instant now) {
        Objects.requireNonNull(now, "业务时间不能为空");
        return status() == OrderStatus.REQUESTED && !now.isBefore(expireAt);
    }

    public Optional<Instant> acceptedAt() {
        return Optional.ofNullable(acceptedAt);
    }

    public Optional<Instant> handoverAt() {
        return Optional.ofNullable(handoverAt);
    }

    public Optional<Instant> completedAt() {
        return Optional.ofNullable(completedAt);
    }

    public Optional<Instant> cancelledAt() {
        return Optional.ofNullable(cancelledAt);
    }

    public Optional<String> cancelActorId() {
        return Optional.ofNullable(cancelActorId);
    }

    public Optional<OrderCancelReason> cancelReason() {
        return Optional.ofNullable(cancelReason);
    }

    /** 取消时填写的补充说明，可能为空字符串。 */
    public String cancelDetail() {
        return cancelDetail == null ? "" : cancelDetail;
    }

    /** 当前状态是否允许取消（REQUESTED 或 WAITING_HANDOVER）。 */
    public boolean canCancel() {
        return state.next(OrderAction.CANCEL).isPresent();
    }

    /** 卖家接单：REQUESTED -> WAITING_HANDOVER。 */
    public void accept(Instant now) {
        Instant timestamp = requireNow(now);
        transition(OrderAction.ACCEPT, OrderStatus.WAITING_HANDOVER);
        acceptedAt = timestamp;
    }

    /** 卖家标记交付：WAITING_HANDOVER -> WAITING_CONFIRMATION。 */
    public void markHandover(Instant now) {
        Instant timestamp = requireNow(now);
        transition(OrderAction.HANDOVER, OrderStatus.WAITING_CONFIRMATION);
        handoverAt = timestamp;
    }

    /** 买家确认完成：WAITING_CONFIRMATION -> COMPLETED。 */
    public void confirm(Instant now) {
        Instant timestamp = requireNow(now);
        transition(OrderAction.CONFIRM, OrderStatus.COMPLETED);
        completedAt = timestamp;
    }

    /**
     * 取消订单（买家取消、卖家拒绝、卖家取消）。
     *
     * <p>只允许在 REQUESTED 或 WAITING_HANDOVER 状态发起；交付之后不能再取消。
     * 要求操作者确实是本订单的买家或卖家，且取消原因与操作者角色匹配。
     *
     * @param reason  取消原因
     * @param actorId 发起取消的账号 ID
     * @param detail  补充说明，可为空
     * @param now     业务时间
     * @throws IllegalStateException    当前状态不允许取消，或操作者/原因不匹配
     * @throws IllegalArgumentException 原因或操作者为空
     */
    public void cancel(OrderCancelReason reason, String actorId, String detail, Instant now) {
        Objects.requireNonNull(reason, "取消原因不能为空");
        if (reason.isSystemSide()) {
            throw new IllegalStateException("「" + reason.label() + "」是系统动作，交易双方不能主动使用");
        }
        String actor = Texts.requireNonBlank(actorId, "操作者ID", Texts.ID_MAX);
        if (!actor.equals(buyerId) && !actor.equals(sellerId)) {
            throw new IllegalStateException("只有本订单的买卖双方可以取消订单");
        }
        if (reason.isBuyerSide() && !actor.equals(buyerId)) {
            throw new IllegalStateException("只有买家可以使用「" + reason.label() + "」");
        }
        if (!reason.isBuyerSide() && !actor.equals(sellerId)) {
            throw new IllegalStateException("只有卖家可以使用「" + reason.label() + "」");
        }
        String normalizedDetail = Texts.optionalTrimmed(detail, "取消说明", Texts.REASON_MAX);
        Instant timestamp = requireNow(now);
        transition(OrderAction.CANCEL, OrderStatus.CANCELLED);
        cancelActorId = actor;
        cancelReason = reason;
        cancelDetail = normalizedDetail;
        cancelledAt = timestamp;
    }

    /** 生成一份独立的深拷贝，供仓储的工作副本使用。快照本身不可变，可直接共享引用。 */
    public Order deepCopy() {
        Order copy = new Order(id, buyerId, sellerId, snapshot, createdAt, expireAt);
        copy.state = this.state;
        copy.acceptedAt = this.acceptedAt;
        copy.handoverAt = this.handoverAt;
        copy.completedAt = this.completedAt;
        copy.cancelledAt = this.cancelledAt;
        copy.cancelActorId = this.cancelActorId;
        copy.cancelReason = this.cancelReason;
        copy.cancelDetail = this.cancelDetail;
        return copy;
    }

    /**
     * 预约超时释放（系统动作）。
     *
     * <p>只允许作用于等待接单的订单，原因为 {@link OrderCancelReason#EXPIRED}，操作者记为系统。
     * 商品的释放规则与普通取消完全一致，由服务层在同一次提交里完成。
     *
     * @throws IllegalStateException 当前状态不是等待接单
     */
    public void expire(Instant now) {
        requireStatus(OrderStatus.REQUESTED, "标记为预约超时");
        Instant timestamp = requireNow(now);
        transition(OrderAction.EXPIRE, OrderStatus.CANCELLED);
        cancelActorId = AuditEvent.SYSTEM_ACTOR;
        cancelReason = OrderCancelReason.EXPIRED;
        cancelDetail = "预约时限内卖家未接单，由入口清理自动释放";
        cancelledAt = timestamp;
    }

    private void transition(OrderAction action, OrderStatus target) {
        OrderStatus next = state.next(action).orElseThrow(() -> new IllegalStateException(
                "订单 " + id + " 不能从「" + status().label() + "」变更为「" + target.label() + "」"));
        state = OrderStates.forStatus(next);
    }

    /** 某些动作要求确定的前驱状态，因为同一个目标状态可能由多个动作到达。 */
    private void requireStatus(OrderStatus expected, String actionLabel) {
        if (status() != expected) {
            throw new IllegalStateException("只有「" + expected.label() + "」订单可以" + actionLabel
                    + "，当前状态：" + status().label());
        }
    }

    private Instant requireNow(Instant now) {
        return Objects.requireNonNull(now, "业务时间不能为空");
    }

    @Override
    public String toString() {
        return "Order[" + id + " " + status().label() + " 买家=" + buyerId + " 卖家=" + sellerId + "]";
    }
}

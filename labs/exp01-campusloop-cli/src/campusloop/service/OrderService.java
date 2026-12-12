package campusloop.service;

import campusloop.domain.AuditAction;
import campusloop.domain.AuditEvent;
import campusloop.domain.Capability;
import campusloop.domain.Listing;
import campusloop.domain.ListingSnapshot;
import campusloop.domain.ListingStatus;
import campusloop.domain.Order;
import campusloop.domain.OrderCancelReason;
import campusloop.domain.OrderStatus;
import campusloop.domain.User;
import campusloop.repository.DataStore;
import campusloop.repository.WorkCopy;
import campusloop.service.dto.OrderView;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * 交易服务：下单、接单、拒绝、交付、确认与交付前取消。
 *
 * <p>商品与订单始终在同一次提交里联动：
 * 下单占用商品、确认后商品转已售、取消后按卖家账号状态释放或下架。
 * 任何校验失败都发生在工作副本上，主存储不会出现「半条订单」或「半次状态变更」。
 */
public final class OrderService extends BaseService {

    /** 默认预约时限：等待接单超过该时长的订单会被命令入口清理释放。 */
    public static final Duration DEFAULT_ORDER_TIMEOUT = Duration.ofMinutes(10);

    private final Duration orderTimeout;

    OrderService(DataStore store, Clock clock, Duration orderTimeout) {
        super(store, clock);
        this.orderTimeout = Objects.requireNonNull(orderTimeout, "预约时限不能为空");
        if (orderTimeout.isNegative()) {
            throw new IllegalArgumentException("预约时限不能为负数");
        }
    }

    /** 当前预约时限。 */
    public Duration orderTimeout() {
        return orderTimeout;
    }

    /**
     * 创建订单。
     *
     * @param confirmed 买家是否已经确认过下单摘要；未确认直接拒绝，避免跳过「先看声明再下单」的流程
     */
    public OrderView createOrder(AuthenticatedSession session, String listingId, boolean confirmed) {
        WorkCopy work = store.beginWorkCopy();
        User buyer = requireActiveActor(work, session, Capability.BUYER, "下单");
        if (!confirmed) {
            throw new ValidationException("请先阅读商品成色、缺陷声明、交接地点与价格摘要，确认后再提交订单");
        }
        Listing listing = requireListing(work, listingId);
        if (listing.sellerId().equals(buyer.id())) {
            throw new BusinessRuleException("不能购买自己发布的商品");
        }
        User seller = requireUser(work, listing.sellerId());
        if (seller.isFrozen()) {
            throw new BusinessRuleException("卖家账号处于冻结状态，暂时无法下单");
        }
        if (!listing.isPurchasable()) {
            throw new BusinessRuleException("该商品当前状态为「" + listing.status().label() + "」，不能下单");
        }

        Instant timestamp = now();
        String orderId = work.nextOrderId();
        ListingSnapshot snapshot = validateInput(() -> ListingSnapshot.capture(listing, buyer.id(), timestamp));
        Instant expireAt = timestamp.plus(orderTimeout);
        Order order = validateInput(() -> Order.create(orderId, buyer.id(), seller.id(), snapshot, timestamp, expireAt));
        applyRule(() -> listing.reserve(orderId));
        work.saveOrder(order);
        work.saveListing(listing);
        recordOrderEvent(work, buyer.id(), AuditAction.CREATE_ORDER, order, null, order.status().label(),
                "买家确认下单摘要后创建订单；商品由「" + ListingStatus.AVAILABLE.label()
                        + "」转为「" + listing.status().label() + "」并绑定订单 " + orderId);
        commit(work);
        return view(order);
    }

    /**
     * 卖家接单：REQUESTED -> WAITING_HANDOVER。冻结卖家也可以接单（既有订单允许履约）。
     *
     * <p>输入过程中也可能跨过截止时间，因此服务层再次检查截止点。到期请求只被拒绝，
     * 不因接单失败而写入事件；独立的入口清理负责提交超时释放与系统事件。
     */
    public OrderView accept(AuthenticatedSession session, String orderId) {
        return new AcceptOrderOperation(store, clock).execute(session, orderId);
    }

    /** 卖家拒绝接单：仅限等待接单的订单，订单取消并按卖家账号状态释放商品。 */
    public OrderView reject(AuthenticatedSession session, String orderId, String detail) {
        WorkCopy work = store.beginWorkCopy();
        User actor = requireActor(work, session);
        Order order = requireOrder(work, orderId);
        requireSameUser(order.sellerId(), actor.id(), "只有本订单的卖家可以拒绝接单");
        if (order.status() != OrderStatus.REQUESTED) {
            throw new BusinessRuleException("只有等待接单的订单可以拒绝，当前状态："
                    + order.status().label() + "（此阶段请使用取消订单）");
        }
        return doCancel(work, order, actor, OrderCancelReason.SELLER_REJECT, detail, AuditAction.REJECT_ORDER);
    }

    /** 卖家标记交付：WAITING_HANDOVER -> WAITING_CONFIRMATION。 */
    public OrderView markHandover(AuthenticatedSession session, String orderId) {
        return new HandoverOrderOperation(store, clock).execute(session, orderId);
    }

    /** 买家确认完成：订单完成，商品转已售并解除预订绑定。 */
    public OrderView confirm(AuthenticatedSession session, String orderId) {
        return new ConfirmOrderOperation(store, clock).execute(session, orderId);
    }

    /**
     * 取消订单（买家取消、卖家接单前拒绝、卖家接单后取消）。
     *
     * <p>只允许在等待接单或等待交付阶段发起；原因由操作者角色决定，交付之后不能取消。
     */
    public OrderView cancel(AuthenticatedSession session, String orderId, String detail) {
        WorkCopy work = store.beginWorkCopy();
        User actor = requireActor(work, session);
        Order order = requireOrder(work, orderId);
        boolean isBuyer = order.buyerId().equals(actor.id());
        boolean isSeller = order.sellerId().equals(actor.id());
        if (!isBuyer && !isSeller) {
            throw new AuthorizationException("只有本订单的买卖双方可以取消订单");
        }
        if (!order.canCancel()) {
            throw new BusinessRuleException("订单当前状态为「" + order.status().label()
                    + "」，不能取消（交付之后的订单不能取消）");
        }
        OrderCancelReason reason;
        if (isBuyer) {
            reason = OrderCancelReason.BUYER_CANCEL;
        } else {
            reason = order.status() == OrderStatus.REQUESTED
                    ? OrderCancelReason.SELLER_REJECT
                    : OrderCancelReason.SELLER_CANCEL;
        }
        AuditAction action = reason == OrderCancelReason.SELLER_REJECT
                ? AuditAction.REJECT_ORDER
                : AuditAction.CANCEL_ORDER;
        return doCancel(work, order, actor, reason, detail, action);
    }

    /**
     * 清理超时订单（系统动作，在任何命令入口调用）。
     *
     * <p>规则（PLAN 9 的可选超时说明）：
     * <ul>
     *   <li>只针对**等待接单**的订单，截止条件为 {@code now >= expireAt}；卖家已接单的订单不受影响；</li>
     *   <li>使用注入的 Clock 判断时间，不睡眠、不启用后台线程；</li>
     *   <li>商品的释放规则与普通取消一致：卖家账号正常则回到可售，卖家已冻结则转为下架；</li>
     *   <li>事件动作为 {@link AuditAction#EXPIRED_ORDER}，操作者记为系统，与用户发起的取消区分开。</li>
     * </ul>
     *
     * <p>清理**不是实时**的：只有下一次进入命令入口时才会发生，这一点在报告里必须如实说明。
     *
     * @return 本次被释放的订单 ID；没有超时订单时为空列表且不产生任何写入
     */
    public List<String> expireOverdueOrders() {
        Instant timestamp = now();
        WorkCopy work = store.beginWorkCopy();
        List<String> expiredOrderIds = new ArrayList<>();
        for (Order order : work.orders().findAll()) {
            if (!order.isExpiredAt(timestamp)) {
                continue;
            }
            Listing listing = requireListing(work, order.listingId());
            User seller = requireUser(work, order.sellerId());
            String orderFrom = order.status().label();
            String listingFrom = listing.status().label();
            applyRule(() -> order.expire(timestamp));
            boolean sellerFrozen = seller.isFrozen();
            if (sellerFrozen) {
                applyRule(() -> listing.withdraw());
            } else {
                applyRule(() -> listing.releaseReservation());
            }
            work.saveOrder(order);
            work.saveListing(listing);
            recordOrderEvent(work, AuditEvent.SYSTEM_ACTOR, AuditAction.EXPIRED_ORDER, order,
                    orderFrom, order.status().label(),
                    "预约超时未接单；商品由「" + listingFrom + "」转为「" + listing.status().label() + "」"
                            + (sellerFrozen ? "（卖家账号已冻结，商品不重新可售）" : ""));
            expiredOrderIds.add(order.id());
        }
        if (expiredOrderIds.isEmpty()) {
            return List.of();
        }
        commit(work);
        return List.copyOf(expiredOrderIds);
    }

    /** 本人参与的订单；管理员可查看全部订单。 */
    public List<OrderView> myOrders(AuthenticatedSession session) {
        User actor = requireActor(session);
        List<Order> own = new ArrayList<>(store.orders().findAllBy(order ->
                order.buyerId().equals(actor.id()) || order.sellerId().equals(actor.id())));
        own.sort(Comparator.comparing(Order::id));
        return toViews(own);
    }

    /** 管理员查看全部订单。 */
    public List<OrderView> allOrders(AuthenticatedSession session) {
        requireAdmin(session, "查看全部订单");
        List<Order> all = new ArrayList<>(store.orders().findAll());
        all.sort(Comparator.comparing(Order::id));
        return toViews(all);
    }

    /** 订单详情：仅本订单的买家、卖家或管理员可以查看。 */
    public OrderView detail(AuthenticatedSession session, String orderId) {
        User actor = requireActor(session);
        Order order = readOrder(orderId);
        if (!actor.hasCapability(Capability.ADMIN)
                && !actor.id().equals(order.buyerId())
                && !actor.id().equals(order.sellerId())) {
            throw new AuthorizationException("只能查看自己参与的订单");
        }
        return view(order);
    }

    // ------------------------------------------------------------------

    /** 取消的公共流程：订单取消 + 商品按卖家账号状态释放或下架，一次提交。 */
    private OrderView doCancel(WorkCopy work, Order order, User actor, OrderCancelReason reason,
                               String detail, AuditAction action) {
        Listing listing = requireListing(work, order.listingId());
        User seller = requireUser(work, order.sellerId());
        String orderFrom = order.status().label();
        String listingFrom = listing.status().label();
        applyRule(() -> order.cancel(reason, actor.id(), detail, now()));
        boolean sellerFrozen = seller.isFrozen();
        if (sellerFrozen) {
            applyRule(() -> listing.withdraw());
        } else {
            applyRule(() -> listing.releaseReservation());
        }
        work.saveOrder(order);
        work.saveListing(listing);
        recordOrderEvent(work, actor.id(), action, order, orderFrom, order.status().label(),
                reason.label() + "；商品由「" + listingFrom + "」转为「" + listing.status().label() + "」"
                        + (sellerFrozen ? "（卖家账号已冻结，商品不重新可售）" : ""));
        commit(work);
        return view(order);
    }

    private OrderView view(Order order) {
        return OrderView.of(order, displayNameOf(order.buyerId()), displayNameOf(order.sellerId()));
    }

    private List<OrderView> toViews(List<Order> orders) {
        List<OrderView> views = new ArrayList<>(orders.size());
        for (Order order : orders) {
            views.add(view(order));
        }
        return List.copyOf(views);
    }
}

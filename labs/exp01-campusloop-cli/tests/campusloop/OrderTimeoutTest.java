package campusloop.test;

import campusloop.domain.AuditAction;
import campusloop.domain.AuditEvent;
import campusloop.domain.ConditionGrade;
import campusloop.domain.Listing;
import campusloop.domain.ListingSnapshot;
import campusloop.domain.ListingStatus;
import campusloop.domain.Order;
import campusloop.domain.OrderCancelReason;
import campusloop.domain.OrderStatus;
import campusloop.service.BusinessRuleException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * P2（预约超时）：时间驱动的释放规则。
 *
 * <p>全部通过可推进的 {@link TestClock} 验证，不使用睡眠等待、不使用后台线程。
 * 清理动作发生在**命令入口**，因此测试直接调用 {@code expireOverdueOrders()} 模拟「下一次进入菜单」。
 */
public final class OrderTimeoutTest {

    private static final Duration TIMEOUT = Duration.ofMinutes(10);

    private OrderTimeoutTest() {
    }

    private static Order order(TestFixture fixture, String orderId) {
        return fixture.app().store().orders().findById(orderId)
                .orElseThrow(() -> new AssertionError("测试夹具问题：订单 " + orderId + " 不存在"));
    }

    private static Listing listing(TestFixture fixture, String listingId) {
        return fixture.app().store().listings().findById(listingId)
                .orElseThrow(() -> new AssertionError("测试夹具问题：商品 " + listingId + " 不存在"));
    }

    /** 未到截止时间不清理；到点后清理一次、释放商品、写系统事件；重复清理不再产生事件。 */
    public static void expiredRequestIsReleasedOnceAtNextEntry() {
        TestClock clock = TestClock.of(TestFixture.CLOCK.instant());
        TestFixture f = new TestFixture(clock, TIMEOUT);
        String listingId = f.approvedListing("超时商品", "100.00");
        String orderId = f.app().orderService().createOrder(f.buyer(), listingId, true).id();
        Assertions.equals(OrderStatus.REQUESTED, order(f, orderId).status(), "下单后等待接单");

        clock.advance(TIMEOUT.minusSeconds(1));
        Assertions.equals(List.of(), f.app().orderService().expireOverdueOrders(), "未到截止时间不应释放");
        Assertions.equals(OrderStatus.REQUESTED, order(f, orderId).status(), "订单仍在等待接单");
        Assertions.equals(ListingStatus.RESERVED, listing(f, listingId).status(), "商品仍为已预订");

        clock.advance(Duration.ofSeconds(1));
        Assertions.equals(List.of(orderId), f.app().orderService().expireOverdueOrders(),
                "到达截止时间（now = deadline）后应释放该订单");

        Order expired = order(f, orderId);
        Assertions.equals(OrderStatus.CANCELLED, expired.status(), "超时订单应被取消");
        Assertions.equals(Optional.of(OrderCancelReason.EXPIRED), expired.cancelReason(), "取消原因应为预约超时");
        Assertions.equals(Optional.of(AuditEvent.SYSTEM_ACTOR), expired.cancelActorId(), "操作者应记为系统");
        Assertions.equals(ListingStatus.AVAILABLE, listing(f, listingId).status(), "卖家正常时商品回到可售");
        Assertions.equals(Optional.empty(), listing(f, listingId).reservedOrderId(), "应清除预订绑定");

        AuditEvent expireEvent = f.app().auditService().allEvents(f.admin()).stream()
                .filter(event -> event.action() == AuditAction.EXPIRED_ORDER)
                .findFirst()
                .orElseThrow(() -> new AssertionError("应记录预约超时事件"));
        Assertions.equals(orderId, expireEvent.targetId(), "超时事件应定位到该订单");
        Assertions.equals(AuditEvent.SYSTEM_ACTOR, expireEvent.actorId(), "超时事件的操作者应为系统");

        int eventsBefore = f.app().auditService().eventCount();
        Assertions.equals(List.of(), f.app().orderService().expireOverdueOrders(), "重复清理不应再次释放");
        Assertions.equals(eventsBefore, f.app().auditService().eventCount(), "重复清理不产生新事件");

        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().orderService().accept(f.seller(), orderId), "超时后卖家不能再接单");
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().orderService().cancel(f.buyer(), orderId, ""), "超时后买家不能重复取消");

        Assertions.equals(OrderStatus.REQUESTED,
                f.app().orderService().createOrder(f.outsider(), listingId, true).status(),
                "释放后的商品可以被重新下单");
    }

    /** 只有等待接单的订单会被超时：卖家接单后即使超过时限也不释放。 */
    public static void acceptedOrdersAreNotExpired() {
        TestClock clock = TestClock.of(TestFixture.CLOCK.instant());
        TestFixture f = new TestFixture(clock, TIMEOUT);
        String listingId = f.approvedListing("已接单商品", "120.00");
        String orderId = f.app().orderService().createOrder(f.buyer(), listingId, true).id();
        f.app().orderService().accept(f.seller(), orderId);

        clock.advance(Duration.ofHours(5));
        Assertions.equals(List.of(), f.app().orderService().expireOverdueOrders(),
                "卖家已接单的订单不受预约时限约束");
        Assertions.equals(OrderStatus.WAITING_HANDOVER, order(f, orderId).status(), "订单仍等待交付");
        Assertions.equals(ListingStatus.RESERVED, listing(f, listingId).status(), "商品仍为已预订");
    }

    /** 输入提示处停留到截止点，不能靠服务调用把到期请求变成已接单。 */
    public static void acceptingAtOrAfterDeadlineIsRejectedWithoutResiduals() {
        for (Duration delay : List.of(TIMEOUT, TIMEOUT.plusSeconds(1))) {
            TestClock clock = TestClock.of(TestFixture.CLOCK.instant());
            TestFixture f = new TestFixture(clock, TIMEOUT);
            String listingId = f.approvedListing("截止接单商品", "100.00");
            String orderId = f.app().orderService().createOrder(f.buyer(), listingId, true).id();
            int eventsBefore = f.app().auditService().eventCount();

            clock.advance(delay);
            Assertions.throwsException(BusinessRuleException.class,
                    () -> f.app().orderService().accept(f.seller(), orderId),
                    "截止点与截止之后都不能接单，清理前也必须拒绝");
            Assertions.equals(OrderStatus.REQUESTED, order(f, orderId).status(), "拒绝接单不半次改变状态");
            Assertions.equals(Optional.empty(), order(f, orderId).acceptedAt(), "拒绝后无接单时间残留");
            Assertions.equals(ListingStatus.RESERVED, listing(f, listingId).status(), "独立清理前商品仍占用");
            Assertions.equals(eventsBefore, f.app().auditService().eventCount(), "接单失败不留下成功事件");

            Assertions.equals(List.of(orderId), f.app().orderService().expireOverdueOrders(),
                    "独立清理仍可释放到期订单");
            Assertions.equals(eventsBefore + 1, f.app().auditService().eventCount(),
                    "仅独立系统清理产生一条超时事件");
        }

        TestClock clock = TestClock.of(TestFixture.CLOCK.instant());
        TestFixture f = new TestFixture(clock, TIMEOUT);
        String listingId = f.approvedListing("截止之前可接单", "100.00");
        String orderId = f.app().orderService().createOrder(f.buyer(), listingId, true).id();
        clock.advance(TIMEOUT.minusNanos(1));
        Assertions.equals(OrderStatus.WAITING_HANDOVER, f.app().orderService().accept(f.seller(), orderId).status(),
                "截止之前一纳秒仍可接单");
    }

    /** 同一入口批量处理不同截止点；提交失败时所有到期订单、商品和事件整体不变。 */
    public static void batchExpiryIsAtomicAndSkipsFutureAndAcceptedOrders() {
        TestClock clock = TestClock.of(TestFixture.CLOCK.instant());
        TestFixture f = new TestFixture(clock, TIMEOUT);
        String firstListing = f.approvedListing("第一件到期商品", "80.00");
        String firstOrder = f.app().orderService().createOrder(f.buyer(), firstListing, true).id();
        String secondListing = f.approvedListing("第二件到期商品", "90.00");
        String secondOrder = f.app().orderService().createOrder(f.outsider(), secondListing, true).id();
        String acceptedListing = f.approvedListing("已接单商品", "100.00");
        String acceptedOrder = f.app().orderService().createOrder(f.buyer(), acceptedListing, true).id();
        f.app().orderService().accept(f.seller(), acceptedOrder);

        clock.advance(Duration.ofMinutes(5));
        String futureListing = f.approvedListing("尚未到期商品", "110.00");
        String futureOrder = f.app().orderService().createOrder(f.buyer(), futureListing, true).id();
        clock.advance(Duration.ofMinutes(5));

        int eventsBefore = f.app().auditService().eventCount();
        f.app().store().setCommitInterceptor(() -> { throw new IllegalStateException("批量清理提交失败"); });
        try {
            Assertions.throwsException(IllegalStateException.class,
                    () -> f.app().orderService().expireOverdueOrders(), "批量提交失败应向上报告");
        } finally {
            f.app().store().clearCommitInterceptor();
        }
        for (String orderId : List.of(firstOrder, secondOrder, futureOrder)) {
            Assertions.equals(OrderStatus.REQUESTED, order(f, orderId).status(), "提交失败后请求状态保持原样");
        }
        for (String listingId : List.of(firstListing, secondListing, acceptedListing, futureListing)) {
            Assertions.equals(ListingStatus.RESERVED, listing(f, listingId).status(), "提交失败后商品状态保持原样");
        }
        Assertions.equals(eventsBefore, f.app().auditService().eventCount(), "提交失败后没有半批超时事件");

        Assertions.equals(List.of(firstOrder, secondOrder), f.app().orderService().expireOverdueOrders(),
                "一次入口只释放本次时刻已到期的两笔订单");
        Assertions.equals(eventsBefore + 2, f.app().auditService().eventCount(), "每笔到期订单各留一条系统事件");
        for (String listingId : List.of(firstListing, secondListing)) {
            Assertions.equals(ListingStatus.AVAILABLE, listing(f, listingId).status(), "所有到期商品均被释放");
            Assertions.equals(Optional.empty(), listing(f, listingId).reservedOrderId(), "所有到期绑定均被清除");
        }
        Assertions.equals(OrderStatus.WAITING_HANDOVER, order(f, acceptedOrder).status(), "已接单订单不被清理");
        Assertions.equals(OrderStatus.REQUESTED, order(f, futureOrder).status(), "未来截止订单不被提前清理");
        Assertions.isTrue(f.app().consistencyService().check(f.admin()).allPassed(), "批量清理后所有不变量成立");
        Assertions.equals(List.of(), f.app().orderService().expireOverdueOrders(), "重复清理不再次产生变更");
    }

    /** 卖家冻结时，超时释放的商品转为下架而不是重新可售（与普通取消规则一致）。 */
    public static void frozenSellerExpiryMovesListingToWithdrawn() {
        TestClock clock = TestClock.of(TestFixture.CLOCK.instant());
        TestFixture f = new TestFixture(clock, TIMEOUT);
        String listingId = f.approvedListing("冻结卖家商品", "150.00");
        String orderId = f.app().orderService().createOrder(f.buyer(), listingId, true).id();
        f.app().userService().freeze(f.admin(), f.sellerId());

        clock.advance(TIMEOUT);
        Assertions.equals(List.of(orderId), f.app().orderService().expireOverdueOrders(), "冻结卖家的超时订单同样被释放");
        Assertions.equals(ListingStatus.WITHDRAWN, listing(f, listingId).status(),
                "卖家冻结时商品应转为已下架，不重新可售");
        Assertions.equals(OrderStatus.CANCELLED, order(f, orderId).status(), "订单已取消");
    }

    /** 系统超时与用户取消是两类不同的事件与原因，交易方不能主动发起「预约超时」。 */
    public static void systemExpiryIsDistinctFromUserCancel() {
        TestClock clock = TestClock.of(TestFixture.CLOCK.instant());
        TestFixture f = new TestFixture(clock, TIMEOUT);

        String userCancelListing = f.approvedListing("用户取消商品", "80.00");
        String userCancelOrderId = f.app().orderService().createOrder(f.buyer(), userCancelListing, true).id();
        f.app().orderService().cancel(f.buyer(), userCancelOrderId, "临时不需要了");

        String expiredListing = f.approvedListing("超时商品", "90.00");
        String expiredOrderId = f.app().orderService().createOrder(f.buyer(), expiredListing, true).id();
        clock.advance(TIMEOUT);
        f.app().orderService().expireOverdueOrders();

        Assertions.equals(Optional.of(OrderCancelReason.BUYER_CANCEL),
                order(f, userCancelOrderId).cancelReason(), "用户取消的原因是买家取消");
        Assertions.equals(Optional.of(OrderCancelReason.EXPIRED),
                order(f, expiredOrderId).cancelReason(), "系统释放的原因是预约超时");

        List<AuditAction> actions = f.app().auditService().allEvents(f.admin()).stream()
                .filter(event -> event.targetId().equals(userCancelOrderId) || event.targetId().equals(expiredOrderId))
                .map(AuditEvent::action)
                .toList();
        Assertions.isTrue(actions.contains(AuditAction.CANCEL_ORDER), "用户取消应记录取消事件");
        Assertions.isTrue(actions.contains(AuditAction.EXPIRED_ORDER), "系统释放应记录超时事件");
        Assertions.isFalse(actions.contains(AuditAction.CANCEL_ORDER) && actions.size() == 1,
                "两类事件不应混为一谈");

        // 领域层拒绝交易方主动使用系统原因
        Order expired = order(f, expiredOrderId);
        Assertions.throwsException(IllegalStateException.class,
                () -> expired.cancel(OrderCancelReason.EXPIRED, f.buyerId(), "", clock.instant()),
                "交易方不能主动发起「预约超时」");
    }

    /** 预约时限必须非负，且订单的截止时间不能早于创建时间。 */
    public static void timeoutConfigurationIsValidated() {
        Assertions.throwsException(IllegalArgumentException.class,
                () -> new TestFixture(TestFixture.CLOCK, Duration.ofMinutes(-1)), "预约时限不能为负数");

        Instant now = TestFixture.CLOCK.instant();
        Listing listing = Listing.publishNew("L900", "U002", "校验用商品", "测试类别",
                new BigDecimal("10.00"), ConditionGrade.GOOD, false, "", "东门", now);
        listing.approve();
        ListingSnapshot snapshot = ListingSnapshot.capture(listing, "U001", now);

        Assertions.throwsException(IllegalArgumentException.class,
                () -> Order.create("O900", "U001", "U002", snapshot, now, now.minusSeconds(1)),
                "预约截止时间不能早于创建时间");
        Assertions.equals(now.plus(Duration.ofMinutes(10)),
                Order.create("O901", "U001", "U002", snapshot, now, now.plus(Duration.ofMinutes(10))).expireAt(),
                "预约截止时间应被完整保留");
    }
}

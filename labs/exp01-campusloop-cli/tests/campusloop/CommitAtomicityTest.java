package campusloop.test;

import campusloop.domain.Listing;
import campusloop.domain.ListingStatus;
import campusloop.domain.OrderStatus;
import campusloop.domain.User;
import campusloop.service.dto.OrderView;

import java.util.Optional;

/**
 * T22：联动提交失败时不得出现部分变更。
 *
 * <p>做法是把「提交失败」注入到存储的提交前置检查里：失败发生时状态引用根本不会被替换，
 * 因此商品、订单、事件与统计都必须保持原样。这里检查的是全部相关对象，而不只是一个返回值。
 */
public final class CommitAtomicityTest {

    /** 注入的提交失败。 */
    private static final RuntimeException INJECTED = new IllegalStateException("注入的提交失败");

    private CommitAtomicityTest() {
    }

    private static Listing listing(TestFixture fixture, String listingId) {
        return fixture.app().store().listings().findById(listingId)
                .orElseThrow(() -> new AssertionError("测试夹具问题：商品 " + listingId + " 不存在"));
    }

    private static User user(TestFixture fixture, String userId) {
        return fixture.app().store().users().findById(userId)
                .orElseThrow(() -> new AssertionError("测试夹具问题：用户 " + userId + " 不存在"));
    }

    private static int completedOrders(TestFixture fixture) {
        return fixture.app().store().orders()
                .findAllBy(order -> order.status() == OrderStatus.COMPLETED)
                .size();
    }

    /** 下单是商品与订单的联动操作：提交失败后不能留下半条订单或半次状态变更。 */
    public static void t22OrderCommitFailureLeavesNothingBehind() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("商品", "100.00");

        int ordersBefore = f.app().store().orders().count();
        int eventsBefore = f.app().auditService().eventCount();

        f.app().store().setCommitInterceptor(() -> {
            throw INJECTED;
        });
        Assertions.throwsException(IllegalStateException.class,
                () -> f.app().orderService().createOrder(f.buyer(), listingId, true), "提交失败应向上传播");
        f.app().store().clearCommitInterceptor();

        Assertions.equals(ListingStatus.AVAILABLE, listing(f, listingId).status(), "商品状态没有半次变更");
        Assertions.equals(Optional.empty(), listing(f, listingId).reservedOrderId(), "商品没有被预订绑定");
        Assertions.equals(ordersBefore, f.app().store().orders().count(), "没有留下半条订单");
        Assertions.equals(eventsBefore, f.app().auditService().eventCount(), "没有留下成功事件");
        Assertions.equals(0, completedOrders(f), "统计没有变化");

        OrderView orderView = f.app().orderService().createOrder(f.buyer(), listingId, true);
        Assertions.equals(OrderStatus.REQUESTED, orderView.status(), "清除注入后可以正常提交");
    }

    /** 冻结是账号与商品的联动操作：提交失败后账号与商品都必须保持原样。 */
    public static void t22FreezeCommitFailureLeavesUserAndListingsIntact() {
        TestFixture f = new TestFixture();
        String availableListing = f.approvedListing("可售商品", "100.00");
        String pendingListing = f.pendingListing("待审核商品", "200.00");

        int eventsBefore = f.app().auditService().eventCount();
        f.app().store().setCommitInterceptor(() -> {
            throw INJECTED;
        });
        Assertions.throwsException(IllegalStateException.class,
                () -> f.app().userService().freeze(f.admin(), f.sellerId()), "提交失败应向上传播");
        f.app().store().clearCommitInterceptor();

        Assertions.isFalse(user(f, f.sellerId()).isFrozen(), "卖家账号没有被冻结");
        Assertions.equals(ListingStatus.AVAILABLE, listing(f, availableListing).status(), "可售商品没有被下架");
        Assertions.equals(ListingStatus.PENDING_REVIEW, listing(f, pendingListing).status(), "待审核商品没有被下架");
        Assertions.equals(eventsBefore, f.app().auditService().eventCount(), "没有留下成功事件");
    }
}

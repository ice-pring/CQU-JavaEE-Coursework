package campusloop.test;

import campusloop.domain.AuditAction;
import campusloop.domain.AuditEvent;
import campusloop.domain.ConditionGrade;
import campusloop.domain.Listing;
import campusloop.domain.ListingStatus;
import campusloop.domain.Order;
import campusloop.domain.OrderCancelReason;
import campusloop.domain.OrderStatus;
import campusloop.domain.Review;
import campusloop.domain.User;
import campusloop.service.AuthorizationException;
import campusloop.service.BusinessRuleException;
import campusloop.service.ValidationException;
import campusloop.service.dto.OrderView;
import campusloop.service.dto.RatingSummary;
import campusloop.service.dto.ReviewView;
import campusloop.service.dto.UserProfile;

import java.util.List;
import java.util.Optional;

/**
 * 服务层测试：覆盖 PLAN 第 8 节的 T01–T18 关键规则，全部直接调用服务（权限、状态、快照、评价）。
 */
public final class ServiceLayerTest {

    private ServiceLayerTest() {
    }

    private static Listing listing(TestFixture fixture, String listingId) {
        return fixture.app().store().listings().findById(listingId)
                .orElseThrow(() -> new AssertionError("测试夹具问题：商品 " + listingId + " 不存在"));
    }

    private static Order order(TestFixture fixture, String orderId) {
        return fixture.app().store().orders().findById(orderId)
                .orElseThrow(() -> new AssertionError("测试夹具问题：订单 " + orderId + " 不存在"));
    }

    private static User user(TestFixture fixture, String userId) {
        return fixture.app().store().users().findById(userId)
                .orElseThrow(() -> new AssertionError("测试夹具问题：用户 " + userId + " 不存在"));
    }

    private static int eventCount(TestFixture fixture) {
        return fixture.app().auditService().eventCount();
    }

    private static int openOrdersOf(TestFixture fixture, String listingId) {
        return fixture.app().store().orders()
                .findAllBy(candidate -> candidate.listingId().equals(listingId) && candidate.status().isOpen())
                .size();
    }

    // ------------------------------------------------------------------
    // T01 完整闭环
    // ------------------------------------------------------------------

    public static void t01FullDealClosedLoop() {
        TestFixture f = new TestFixture();
        String listingId = f.pendingListing("二手教材", "100.00");
        Assertions.equals(ListingStatus.PENDING_REVIEW, listing(f, listingId).status(), "发布后应为待审核");

        f.app().listingService().approve(f.admin(), listingId);
        Assertions.equals(ListingStatus.AVAILABLE, listing(f, listingId).status(), "审核后应为可售");

        Assertions.throwsException(ValidationException.class,
                () -> f.app().orderService().createOrder(f.buyer(), listingId, false),
                "未确认下单摘要不能创建订单");

        OrderView orderView = f.app().orderService().createOrder(f.buyer(), listingId, true);
        Assertions.equals(OrderStatus.REQUESTED, orderView.status(), "下单后应等待卖家接单");
        Assertions.equals(ListingStatus.RESERVED, listing(f, listingId).status(), "下单后商品应被预订");

        f.app().orderService().accept(f.seller(), orderView.id());
        f.app().orderService().markHandover(f.seller(), orderView.id());
        f.app().orderService().confirm(f.buyer(), orderView.id());

        Order completed = order(f, orderView.id());
        Assertions.equals(OrderStatus.COMPLETED, completed.status(), "确认后订单应完成");
        Assertions.equals(ListingStatus.SOLD, listing(f, listingId).status(), "确认后商品应为已售");
        Assertions.equals(Optional.empty(), listing(f, listingId).reservedOrderId(), "成交后应清除预订绑定");
        Assertions.equals(f.buyerId(), completed.buyerId(), "订单买家正确");
        Assertions.equals(f.sellerId(), completed.sellerId(), "订单卖家正确");
        Assertions.equals(listingId, completed.listingId(), "订单关联商品正确");
        Assertions.equals(1, completed.snapshot().listingVersion(), "快照记录下单时的内容版本");

        ReviewView review = f.app().reviewService().submit(f.buyer(), orderView.id(), 5, "书很新，沟通顺畅");
        Assertions.equals(5, review.rating(), "评价评分正确");
        Assertions.equals(1, f.app().store().reviews().count(), "只有一条评价");
        Assertions.equals("5.0", f.app().reviewService().ratingSummary(f.sellerId()).averageText(), "卖家评分正确");

        List<AuditEvent> timeline = f.app().auditService().eventsForOrder(f.buyer(), orderView.id());
        Assertions.isTrue(timeline.size() >= 5, "时间线应包含发布、审核、下单、接单、交付、确认与评价等记录");
    }

    // ------------------------------------------------------------------
    // T02 越权与伪造操作者
    // ------------------------------------------------------------------

    public static void t02PermissionsCannotBeBypassed() {
        TestFixture f = new TestFixture();
        String pendingId = f.pendingListing("待审核商品", "50.00");

        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().listingService().approve(f.buyer(), pendingId), "普通用户不能审核商品");
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().listingService().platformDelist(f.buyer(), pendingId, "越权下架"),
                "普通用户不能平台下架");
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().userService().listUsers(f.buyer()), "普通用户不能查看用户列表");
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().userService().freeze(f.buyer(), f.sellerId()), "普通用户不能冻结账号");
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().userService().freeze(f.admin(), f.adminId()), "管理员账号不可被冻结");
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().auditService().allEvents(f.buyer()), "普通用户不能查看全部记录");

        String approvedId = f.approvedListing("可售商品", "60.00");
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().orderService().createOrder(f.admin(), approvedId, true),
                "管理员具备 ADMIN 能力，不参与交易");

        OrderView orderView = f.app().orderService().createOrder(f.buyer(), approvedId, true);
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().orderService().accept(f.admin(), orderView.id()), "管理员不能代替卖家接单");
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().orderService().detail(f.outsider(), orderView.id()), "非参与方不能查看订单详情");

        UserProfile profile = f.app().userService().profileOf(f.buyerId()).orElseThrow();
        Assertions.equals("校园用户", profile.roleLabel(), "注册只能创建校园用户");
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().orderService().createOrder(null, approvedId, true), "未登录不能下单");

        Assertions.equals(ListingStatus.PENDING_REVIEW, listing(f, pendingId).status(), "越权审核未产生任何变更");
    }

    // ------------------------------------------------------------------
    // T03 购买自己的商品
    // ------------------------------------------------------------------

    public static void t03CannotBuyOwnListing() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("自己的商品", "30.00");

        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().orderService().createOrder(f.seller(), listingId, true), "不能购买自己的商品");
        Assertions.equals(ListingStatus.AVAILABLE, listing(f, listingId).status(), "商品未被占用");
        Assertions.equals(Optional.empty(), listing(f, listingId).reservedOrderId(), "没有产生预订绑定");
        Assertions.equals(0, f.app().store().orders().count(), "没有生成订单");
    }

    // ------------------------------------------------------------------
    // T04 第二个买家购买已预订商品
    // ------------------------------------------------------------------

    public static void t04SecondBuyerCannotTakeReservedListing() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("紧俏商品", "80.00");
        OrderView first = f.app().orderService().createOrder(f.buyer(), listingId, true);

        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().orderService().createOrder(f.outsider(), listingId, true),
                "已预订商品不能被第二个买家下单");
        Assertions.equals(1, openOrdersOf(f, listingId), "同一商品只能有一个未终结订单");
        Assertions.equals(Optional.of(first.id()), listing(f, listingId).reservedOrderId(),
                "预订仍绑定第一个订单");
    }

    // ------------------------------------------------------------------
    // T05 / T06 / T07 越权履约与跳过前置状态
    // ------------------------------------------------------------------

    public static void t05NonOwnerSellerCannotAcceptOrHandover() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("商品", "10.00");
        OrderView orderView = f.app().orderService().createOrder(f.buyer(), listingId, true);

        int before = eventCount(f);
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().orderService().accept(f.outsider(), orderView.id()), "非本单卖家不能接单");
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().orderService().accept(f.buyer(), orderView.id()), "买家不能替卖家接单");
        Assertions.equals(OrderStatus.REQUESTED, order(f, orderView.id()).status(), "订单状态未变");
        Assertions.isTrue(order(f, orderView.id()).acceptedAt().isEmpty(), "没有写入接单时间");
        Assertions.equals(before, eventCount(f), "失败请求不产生成功事件");

        f.app().orderService().accept(f.seller(), orderView.id());
        int afterAccept = eventCount(f);
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().orderService().markHandover(f.outsider(), orderView.id()), "非本单卖家不能标记交付");
        Assertions.equals(OrderStatus.WAITING_HANDOVER, order(f, orderView.id()).status(), "订单状态未变");
        Assertions.equals(afterAccept, eventCount(f), "失败请求不产生成功事件");
    }

    public static void t06NonBuyerCannotConfirm() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("商品", "10.00");
        OrderView orderView = f.app().orderService().createOrder(f.buyer(), listingId, true);
        f.app().orderService().accept(f.seller(), orderView.id());
        f.app().orderService().markHandover(f.seller(), orderView.id());

        int before = eventCount(f);
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().orderService().confirm(f.outsider(), orderView.id()), "非本单买家不能确认");
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().orderService().confirm(f.seller(), orderView.id()), "卖家不能代替买家确认");
        Assertions.equals(OrderStatus.WAITING_CONFIRMATION, order(f, orderView.id()).status(), "订单状态未变");
        Assertions.equals(ListingStatus.RESERVED, listing(f, listingId).status(), "商品仍属于原订单预订");
        Assertions.equals(before, eventCount(f), "失败请求不产生成功事件");
    }

    public static void t07CannotSkipPreconditions() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("商品", "20.00");
        OrderView orderView = f.app().orderService().createOrder(f.buyer(), listingId, true);

        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().orderService().markHandover(f.seller(), orderView.id()), "未接单不能直接交付");
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().orderService().confirm(f.buyer(), orderView.id()), "未交付不能直接确认");
        Order stored = order(f, orderView.id());
        Assertions.equals(OrderStatus.REQUESTED, stored.status(), "订单状态未变");
        Assertions.isTrue(stored.handoverAt().isEmpty(), "没有写入交付时间");
        Assertions.isTrue(stored.completedAt().isEmpty(), "没有写入完成时间");
        Assertions.equals(ListingStatus.RESERVED, listing(f, listingId).status(), "商品仍为已预订");
    }

    // ------------------------------------------------------------------
    // T08 / T09 取消原因与重新下单
    // ------------------------------------------------------------------

    public static void t08CancelReasonsAndReservationRelease() {
        TestFixture f = new TestFixture();

        String buyerListing = f.approvedListing("商品A", "10.00");
        OrderView buyerOrder = f.app().orderService().createOrder(f.buyer(), buyerListing, true);
        f.app().orderService().cancel(f.buyer(), buyerOrder.id(), "临时不需要了");
        Order cancelled = order(f, buyerOrder.id());
        Assertions.equals(OrderStatus.CANCELLED, cancelled.status(), "买家取消后订单应取消");
        Assertions.equals(Optional.of(OrderCancelReason.BUYER_CANCEL), cancelled.cancelReason(), "保存买家取消原因");
        Assertions.equals("临时不需要了", cancelled.cancelDetail(), "保存取消说明");
        Assertions.equals(ListingStatus.AVAILABLE, listing(f, buyerListing).status(), "取消后商品回到可售");
        Assertions.equals(Optional.empty(), listing(f, buyerListing).reservedOrderId(), "取消后清除预订绑定");

        String rejectedListing = f.approvedListing("商品B", "20.00");
        OrderView rejectedOrder = f.app().orderService().createOrder(f.buyer(), rejectedListing, true);
        f.app().orderService().reject(f.seller(), rejectedOrder.id(), "已经卖给别人了");
        Assertions.equals(Optional.of(OrderCancelReason.SELLER_REJECT),
                order(f, rejectedOrder.id()).cancelReason(), "卖家拒绝使用卖家拒绝原因");
        Assertions.equals(ListingStatus.AVAILABLE, listing(f, rejectedListing).status(), "拒绝后商品回到可售");

        String sellerCancelListing = f.approvedListing("商品C", "30.00");
        OrderView sellerCancelOrder = f.app().orderService().createOrder(f.buyer(), sellerCancelListing, true);
        f.app().orderService().accept(f.seller(), sellerCancelOrder.id());
        f.app().orderService().cancel(f.seller(), sellerCancelOrder.id(), "商品损坏");
        Assertions.equals(Optional.of(OrderCancelReason.SELLER_CANCEL),
                order(f, sellerCancelOrder.id()).cancelReason(), "接单后取消使用卖家取消原因");
        Assertions.equals(ListingStatus.AVAILABLE, listing(f, sellerCancelListing).status(), "取消后商品回到可售");
    }

    public static void t09ReorderAfterCancel() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("商品", "15.00");
        OrderView first = f.app().orderService().createOrder(f.buyer(), listingId, true);
        f.app().orderService().cancel(f.buyer(), first.id(), "");

        OrderView second = f.app().orderService().createOrder(f.outsider(), listingId, true);
        Assertions.equals(ListingStatus.RESERVED, listing(f, listingId).status(), "重新下单后商品再次被预订");
        Assertions.equals(Optional.of(second.id()), listing(f, listingId).reservedOrderId(), "绑定新订单");
        Assertions.equals(2, f.app().store().orders().count(), "旧订单保留在历史中，不被删除");
        Assertions.equals(1, openOrdersOf(f, listingId), "仍然只有一个未终结订单");
    }

    // ------------------------------------------------------------------
    // T10 / T11 / T12 冻结与解冻
    // ------------------------------------------------------------------

    public static void t10FrozenSellerStillFulfilsAndCancelGoesWithdrawn() {
        TestFixture f = new TestFixture();
        String fulfilListing = f.approvedListing("履约商品", "50.00");
        OrderView fulfilOrder = f.app().orderService().createOrder(f.buyer(), fulfilListing, true);
        String cancelListing = f.approvedListing("取消商品", "60.00");
        OrderView cancelOrder = f.app().orderService().createOrder(f.outsider(), cancelListing, true);
        String availableListing = f.approvedListing("冻结前可售", "70.00");
        String pendingListing = f.pendingListing("冻结前待审核", "80.00");

        f.app().userService().freeze(f.admin(), f.sellerId());

        Assertions.isTrue(user(f, f.sellerId()).isFrozen(), "卖家已冻结");
        Assertions.equals(ListingStatus.WITHDRAWN, listing(f, availableListing).status(), "冻结时下架可售商品");
        Assertions.equals(ListingStatus.WITHDRAWN, listing(f, pendingListing).status(), "冻结时下架待审核商品");
        Assertions.equals(ListingStatus.RESERVED, listing(f, fulfilListing).status(), "已预订商品不受冻结影响");
        Assertions.equals(ListingStatus.RESERVED, listing(f, cancelListing).status(), "已预订商品不受冻结影响");

        f.app().orderService().accept(f.seller(), fulfilOrder.id());
        f.app().orderService().markHandover(f.seller(), fulfilOrder.id());
        Assertions.equals(OrderStatus.WAITING_CONFIRMATION, order(f, fulfilOrder.id()).status(),
                "冻结卖家仍可履约既有订单");

        f.app().orderService().cancel(f.outsider(), cancelOrder.id(), "卖家已冻结");
        Assertions.equals(OrderStatus.CANCELLED, order(f, cancelOrder.id()).status(), "既有订单可以取消");
        Assertions.equals(ListingStatus.WITHDRAWN, listing(f, cancelListing).status(),
                "冻结卖家订单取消后商品下架而不是重新可售");
        Assertions.equals(Optional.empty(), listing(f, cancelListing).reservedOrderId(), "取消后清除预订绑定");

        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().listingService().publish(f.seller(), "冻结后新商品", "类别", "5.00",
                        ConditionGrade.GOOD, false, "", "东门"),
                "冻结账号不能发布新商品");
    }

    public static void t11FrozenBuyerKeepsExistingOrdersOnly() {
        TestFixture f = new TestFixture();
        String firstListing = f.approvedListing("商品1", "10.00");
        OrderView orderView = f.app().orderService().createOrder(f.buyer(), firstListing, true);
        String secondListing = f.approvedListing("商品2", "20.00");

        f.app().userService().freeze(f.admin(), f.buyerId());

        f.app().orderService().accept(f.seller(), orderView.id());
        f.app().orderService().markHandover(f.seller(), orderView.id());
        f.app().orderService().confirm(f.buyer(), orderView.id());
        Assertions.equals(OrderStatus.COMPLETED, order(f, orderView.id()).status(), "冻结买家仍可确认既有订单");

        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().orderService().createOrder(f.buyer(), secondListing, true), "冻结买家不能新下单");

        ReviewView review = f.app().reviewService().submit(f.buyer(), orderView.id(), 4, "还不错");
        Assertions.equals(4, review.rating(), "冻结买家仍可对已完成订单做出首次评价");
    }

    public static void t12UnfreezeDoesNotRelist() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("商品", "10.00");
        f.app().userService().freeze(f.admin(), f.sellerId());
        Assertions.equals(ListingStatus.WITHDRAWN, listing(f, listingId).status(), "冻结后商品下架");

        f.app().userService().unfreeze(f.admin(), f.sellerId());
        Assertions.isFalse(user(f, f.sellerId()).isFrozen(), "账号恢复正常");
        Assertions.equals(ListingStatus.WITHDRAWN, listing(f, listingId).status(), "解冻不自动重新上架");

        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().orderService().createOrder(f.buyer(), listingId, true), "已下架商品不能下单");

        f.app().listingService().resubmit(f.seller(), listingId);
        Assertions.equals(ListingStatus.PENDING_REVIEW, listing(f, listingId).status(), "重新提交后回到待审核");
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().orderService().createOrder(f.buyer(), listingId, true), "待审核商品不能下单");

        f.app().listingService().approve(f.admin(), listingId);
        OrderView orderView = f.app().orderService().createOrder(f.buyer(), listingId, true);
        Assertions.equals(OrderStatus.REQUESTED, orderView.status(), "重新审核后可以下单");
    }

    // ------------------------------------------------------------------
    // T13 / T14 交付后取消、重复动作
    // ------------------------------------------------------------------

    public static void t13NoCancelAfterHandoverAndNoDelistOfReserved() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("商品", "10.00");
        OrderView orderView = f.app().orderService().createOrder(f.buyer(), listingId, true);
        f.app().orderService().accept(f.seller(), orderView.id());
        f.app().orderService().markHandover(f.seller(), orderView.id());

        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().orderService().cancel(f.buyer(), orderView.id(), ""), "交付后买家不能取消");
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().orderService().cancel(f.seller(), orderView.id(), ""), "交付后卖家不能取消");
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().listingService().withdraw(f.seller(), listingId), "已预订商品不能下架");
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().listingService().edit(f.seller(), listingId, "改名", "类别", "11.00",
                        ConditionGrade.GOOD, false, "", "东门"),
                "已预订商品不能编辑内容");
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().listingService().platformDelist(f.admin(), listingId, "违规下架"),
                "已预订商品不能平台直接下架");
        Assertions.equals(ListingStatus.RESERVED, listing(f, listingId).status(), "商品状态始终未变");
        Assertions.equals(OrderStatus.WAITING_CONFIRMATION, order(f, orderView.id()).status(), "订单状态始终未变");
    }

    public static void t14RepeatedActionsRejectedWithoutExtraEvents() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("商品", "10.00");
        OrderView orderView = f.app().orderService().createOrder(f.buyer(), listingId, true);

        f.app().orderService().accept(f.seller(), orderView.id());
        int afterAccept = eventCount(f);
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().orderService().accept(f.seller(), orderView.id()), "重复接单被拒绝");
        Assertions.equals(afterAccept, eventCount(f), "重复接单不增加事件");

        f.app().orderService().markHandover(f.seller(), orderView.id());
        int afterHandover = eventCount(f);
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().orderService().markHandover(f.seller(), orderView.id()), "重复交付被拒绝");
        Assertions.equals(afterHandover, eventCount(f), "重复交付不增加事件");

        f.app().orderService().confirm(f.buyer(), orderView.id());
        int afterConfirm = eventCount(f);
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().orderService().confirm(f.buyer(), orderView.id()), "重复确认被拒绝");
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().orderService().cancel(f.buyer(), orderView.id(), ""), "已完成订单不能取消");
        Assertions.equals(afterConfirm, eventCount(f), "重复动作不增加事件");

        f.app().reviewService().submit(f.buyer(), orderView.id(), 5, "很好");
        int afterReview = eventCount(f);
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().reviewService().submit(f.buyer(), orderView.id(), 1, "再评一次"), "重复评价被拒绝");
        Assertions.equals(afterReview, eventCount(f), "重复评价不增加事件");
        Assertions.equals(1, f.app().store().reviews().count(), "每个订单只有一条评价");
    }

    // ------------------------------------------------------------------
    // T15 / T16 评价限制与隐藏
    // ------------------------------------------------------------------

    public static void t15ReviewRestrictions() {
        TestFixture f = new TestFixture();
        String pendingReviewListing = f.approvedListing("商品1", "10.00");
        OrderView unfinished = f.app().orderService().createOrder(f.buyer(), pendingReviewListing, true);
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().reviewService().submit(f.buyer(), unfinished.id(), 5, "还没完成"),
                "未完成订单不能评价");

        String finishedListing = f.approvedListing("商品2", "20.00");
        OrderView finished = f.app().orderService().createOrder(f.buyer(), finishedListing, true);
        f.app().orderService().accept(f.seller(), finished.id());
        f.app().orderService().markHandover(f.seller(), finished.id());
        f.app().orderService().confirm(f.buyer(), finished.id());

        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().reviewService().submit(f.outsider(), finished.id(), 5, "路人评价"),
                "非本单买家不能评价");
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().reviewService().submit(f.seller(), finished.id(), 5, "给自己刷评"),
                "卖家不能给自己的成交刷评");
        Assertions.throwsException(ValidationException.class,
                () -> f.app().reviewService().submit(f.buyer(), finished.id(), 6, "越界评分"), "评分 6 应被拒绝");
        Assertions.throwsException(ValidationException.class,
                () -> f.app().reviewService().submit(f.buyer(), finished.id(), 0, "越界评分"), "评分 0 应被拒绝");

        f.app().reviewService().submit(f.buyer(), finished.id(), 5, "很满意");
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().reviewService().submit(f.buyer(), finished.id(), 4, "再来一条"), "重复评价被拒绝");

        RatingSummary summary = f.app().reviewService().ratingSummary(f.sellerId());
        Assertions.equals(1, summary.visibleCount(), "可见评价数量为 1");
        Assertions.equals("5.0", summary.averageText(), "平均分计算正确");
    }

    public static void t16AdminHidesReviewAndRecomputesSummary() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("商品", "10.00");
        OrderView orderView = f.app().orderService().createOrder(f.buyer(), listingId, true);
        f.app().orderService().accept(f.seller(), orderView.id());
        f.app().orderService().markHandover(f.seller(), orderView.id());
        f.app().orderService().confirm(f.buyer(), orderView.id());
        ReviewView review = f.app().reviewService().submit(f.buyer(), orderView.id(), 5, "很满意");

        RatingSummary before = f.app().reviewService().ratingSummary(f.sellerId());
        Assertions.equals(1, before.visibleCount(), "隐藏前有 1 条可见评价");

        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().reviewService().hide(f.buyer(), review.id(), "买家不能隐藏"),
                "普通用户不能隐藏评价");
        f.app().reviewService().hide(f.admin(), review.id(), "内容含违规信息");

        RatingSummary after = f.app().reviewService().ratingSummary(f.sellerId());
        Assertions.equals(0, after.visibleCount(), "隐藏后可见评价统计重算");
        Assertions.equals("暂无评价", after.averageText(), "没有可见评价时显示暂无评价");

        Review stored = f.app().store().reviews().findById(review.id())
                .orElseThrow(() -> new AssertionError("评价应仍然存在"));
        Assertions.isFalse(stored.isVisible(), "评价已不可见");
        Assertions.equals("很满意", stored.content(), "隐藏不删除原文");

        AuditEvent hideEvent = f.app().auditService().allEvents(f.admin()).stream()
                .filter(event -> event.action() == AuditAction.HIDE_REVIEW)
                .findFirst()
                .orElseThrow(() -> new AssertionError("应记录隐藏评价的事件"));
        Assertions.equals("内容含违规信息", hideEvent.reason(), "隐藏原因被记录");
        Assertions.equals(review.id(), hideEvent.targetId(), "事件能定位被隐藏的评价");
    }

    // ------------------------------------------------------------------
    // T17 取消后改价再下单
    // ------------------------------------------------------------------

    public static void t17SnapshotStableAfterPriceChange() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("原价商品", "200.00");
        OrderView first = f.app().orderService().createOrder(f.buyer(), listingId, true);
        f.app().orderService().cancel(f.buyer(), first.id(), "先不买了");

        f.app().listingService().withdraw(f.seller(), listingId);
        f.app().listingService().edit(f.seller(), listingId, "改名后的商品", "教材", "150.00",
                ConditionGrade.USABLE, true, "有折痕", "南门");
        f.app().listingService().resubmit(f.seller(), listingId);
        f.app().listingService().approve(f.admin(), listingId);
        OrderView second = f.app().orderService().createOrder(f.outsider(), listingId, true);

        Order oldOrder = order(f, first.id());
        Order newOrder = order(f, second.id());
        Assertions.equals("200.00", oldOrder.snapshot().price().toPlainString(), "旧订单快照价格不随后续改价变化");
        Assertions.equals("原价商品", oldOrder.snapshot().title(), "旧订单快照标题不随后续修改变化");
        Assertions.equals(1, oldOrder.snapshot().listingVersion(), "旧订单快照记录原内容版本");
        Assertions.equals("150.00", newOrder.snapshot().price().toPlainString(), "新订单使用新价格");
        Assertions.equals(2, newOrder.snapshot().listingVersion(), "新订单使用新内容版本");
        Assertions.notEquals(newOrder.snapshot().title(), oldOrder.snapshot().title(), "新旧订单标题不同");
        Assertions.equals(2, listing(f, listingId).version(), "商品内容版本为 2");
    }

    // ------------------------------------------------------------------
    // T18 待审核 / 已下架 / 编辑后未重新审核
    // ------------------------------------------------------------------

    public static void t18PendingAndRejectedListingsCannotBeOrdered() {
        TestFixture f = new TestFixture();
        String pendingId = f.pendingListing("待审核商品", "30.00");
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().orderService().createOrder(f.buyer(), pendingId, true), "待审核商品不能下单");

        String rejectedId = f.pendingListing("将被拒绝的商品", "40.00");
        f.app().listingService().reject(f.admin(), rejectedId, "信息不完整");
        Assertions.equals(ListingStatus.WITHDRAWN, listing(f, rejectedId).status(), "审核拒绝后为已下架");
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().orderService().createOrder(f.buyer(), rejectedId, true), "已下架商品不能下单");

        f.app().listingService().edit(f.seller(), rejectedId, "补充说明后的商品", "教材", "45.00",
                ConditionGrade.GOOD, false, "", "东门");
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().orderService().createOrder(f.buyer(), rejectedId, true), "编辑后未重新审核不能下单");
        Assertions.throwsException(BusinessRuleException.class,
                () -> f.app().listingService().approve(f.admin(), rejectedId), "已下架商品不能直接审核通过");

        f.app().listingService().resubmit(f.seller(), rejectedId);
        Assertions.equals(ListingStatus.PENDING_REVIEW, listing(f, rejectedId).status(), "重新提交后为待审核");
        f.app().listingService().approve(f.admin(), rejectedId);
        OrderView orderView = f.app().orderService().createOrder(f.buyer(), rejectedId, true);
        Assertions.equals(OrderStatus.REQUESTED, orderView.status(), "重新审核通过后可以下单");
    }
}

package campusloop.test;

import campusloop.domain.Administrator;
import campusloop.domain.CampusMember;
import campusloop.domain.Capability;
import campusloop.domain.ConditionGrade;
import campusloop.domain.Listing;
import campusloop.domain.ListingSnapshot;
import campusloop.domain.ListingStatus;
import campusloop.domain.MemberKind;
import campusloop.domain.Order;
import campusloop.domain.OrderCancelReason;
import campusloop.domain.OrderStatus;
import campusloop.domain.Review;
import campusloop.domain.Texts;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

/**
 * P0A 领域模型测试：只验证实体本身能独立保证的规则（状态迁移、校验、快照不变、能力与冻结）。
 *
 * <p>权限、仓储唯一性、联动提交等需要服务层的场景在 P0B 的测试里覆盖。
 */
public final class DomainModelTest {

    private static final Instant T0 = Instant.parse("2026-10-13T04:00:00Z");

    /** 领域测试里构造订单时统一使用的预约截止偏移。 */
    private static final java.time.Duration DEADLINE_OFFSET = java.time.Duration.ofMinutes(10);

    private DomainModelTest() {
    }

    // ------------------------------------------------------------------
    // 商品状态机
    // ------------------------------------------------------------------

    public static void listingLifecycleAndIllegalTransitions() {
        Listing listing = newListing("L001", "U001");
        Assertions.equals(ListingStatus.PENDING_REVIEW, listing.status(), "新发布商品应为待审核");
        Assertions.equals(1, listing.version(), "新商品内容版本应为 1");
        Assertions.isFalse(listing.isPurchasable(), "待审核商品不可下单");

        Assertions.throwsException(IllegalStateException.class, () -> listing.reserve("O000"),
                "待审核商品不能被预订");

        listing.approve();
        Assertions.equals(ListingStatus.AVAILABLE, listing.status(), "审核通过后应为可售");
        Assertions.isTrue(listing.isPurchasable(), "可售商品可下单");

        listing.reserve("O001");
        Assertions.equals(ListingStatus.RESERVED, listing.status(), "下单占用后应为已预订");
        Assertions.isTrue(listing.isReserved(), "预订标记应生效");
        Assertions.equals(Optional.of("O001"), listing.reservedOrderId(), "预订应绑定订单 ID");

        Assertions.throwsException(IllegalStateException.class, listing::approve, "已预订商品不能再次批准");

        listing.markSold();
        Assertions.equals(ListingStatus.SOLD, listing.status(), "买家确认后应为已售");
        Assertions.equals(Optional.empty(), listing.reservedOrderId(), "成交后应清除预订绑定");
        Assertions.throwsException(IllegalStateException.class, () -> listing.reserve("O002"), "已售商品不能再被预订");
        Assertions.throwsException(IllegalStateException.class, listing::withdraw, "已售商品不能下架");
    }

    public static void reservedListingCanBeReleasedOrWithdrawnButNotSoldTwice() {
        Listing listing = newListing("L002", "U001");
        listing.approve();
        listing.reserve("O010");
        listing.releaseReservation();
        Assertions.equals(ListingStatus.AVAILABLE, listing.status(), "取消订单后商品回到可售");
        Assertions.equals(Optional.empty(), listing.reservedOrderId(), "释放预订后应清除绑定");

        listing.reserve("O011");
        listing.withdraw();
        Assertions.equals(ListingStatus.WITHDRAWN, listing.status(), "冻结卖家取消后商品应下架");
        Assertions.equals(Optional.empty(), listing.reservedOrderId(), "下架应清除预订绑定");

        listing.resubmitForReview();
        Assertions.equals(ListingStatus.PENDING_REVIEW, listing.status(), "重新提交后回到待审核");
    }

    public static void contentEditRequiresWithdrawnAndBumpsVersion() {
        Listing listing = newListing("L003", "U001");
        listing.approve();
        Assertions.throwsException(IllegalStateException.class,
                () -> listing.applyContentEdit("新标题", "类别", new BigDecimal("88.00"),
                        ConditionGrade.GOOD, false, "", "东门"),
                "可售商品不能直接编辑");

        listing.withdraw();
        Assertions.equals(ListingStatus.WITHDRAWN, listing.status(), "下架后状态应为已下架");

        listing.applyContentEdit("新标题", "类别", new BigDecimal("88.00"),
                ConditionGrade.USABLE, true, "外壳有裂纹", "东门");
        Assertions.equals(2, listing.version(), "内容修改后版本应递增到 2");
        Assertions.equals("88.00", listing.price().toPlainString(), "价格应更新");
        Assertions.equals("外壳有裂纹", listing.defectDescription(), "缺陷说明应更新");
        Assertions.equals("外壳有裂纹", listing.defectDisclosure(), "有缺陷时展示缺陷描述");

        listing.resubmitForReview();
        Assertions.equals(ListingStatus.PENDING_REVIEW, listing.status(), "重新提交后应为待审核");
        Assertions.equals(2, listing.version(), "状态变化不应改变内容版本");
        listing.approve();
        Assertions.equals(2, listing.version(), "审核通过不应改变内容版本");
    }

    // ------------------------------------------------------------------
    // 字段校验
    // ------------------------------------------------------------------

    public static void priceValidation() {
        Assertions.throwsException(IllegalArgumentException.class, () -> newListingWithPrice("0"), "价格 0 应被拒绝");
        Assertions.throwsException(IllegalArgumentException.class, () -> newListingWithPrice("-1"), "负价格应被拒绝");
        Assertions.throwsException(IllegalArgumentException.class, () -> newListingWithPrice("100.555"),
                "三位小数应被拒绝");
        Assertions.throwsException(IllegalArgumentException.class, () -> newListingWithPrice("100000"),
                "超过 99999.99 应被拒绝");
        Assertions.throwsException(IllegalArgumentException.class, () -> newListingWithPrice("abc"),
                "非数字应被拒绝");
        Assertions.equals("100.50", newListingWithPrice("100.5").price().toPlainString(), "价格应规范为两位小数");
        Assertions.equals("99999.99", newListingWithPrice("99999.99").price().toPlainString(), "上限价格应被接受");
    }

    public static void defectDeclarationRules() {
        Assertions.throwsException(IllegalArgumentException.class,
                () -> Listing.publishNew("L004", "U001", "有缺陷商品", "其他", new BigDecimal("10.00"),
                        ConditionGrade.USABLE, true, "   ", "东门", T0),
                "声明有缺陷时缺陷说明不能为空");

        Listing listing = Listing.publishNew("L005", "U001", "无缺陷商品", "其他", new BigDecimal("10.00"),
                ConditionGrade.LIKE_NEW, false, "卖家随手写的备注", "东门", T0);
        Assertions.equals("", listing.defectDescription(), "声明无已知缺陷时不保存缺陷描述");
        Assertions.equals("卖家声明无已知缺陷", listing.defectDisclosure(), "无缺陷时展示固定声明");

        Assertions.throwsException(IllegalArgumentException.class,
                () -> Listing.publishNew("L006", "U001", "  ", "其他", new BigDecimal("10.00"),
                        ConditionGrade.GOOD, false, "", "东门", T0),
                "空标题应被拒绝");
    }

    // ------------------------------------------------------------------
    // 订单状态机与取消规则
    // ------------------------------------------------------------------

    public static void orderLifecycleAndStatePreconditions() {
        Listing listing = newListing("L007", "U001");
        listing.approve();
        Order order = Order.create("O100", "U002", "U001", ListingSnapshot.capture(listing, "U002", T0), T0,
                T0.plus(DEADLINE_OFFSET));
        Assertions.equals(OrderStatus.REQUESTED, order.status(), "下单后订单应等待卖家接单");
        Assertions.equals("L007", order.listingId(), "订单应关联下单商品");
        Assertions.isTrue(order.status().isOpen(), "新订单是未终结状态");

        Assertions.throwsException(IllegalStateException.class, () -> order.markHandover(T0), "未接单不能直接交付");
        Assertions.throwsException(IllegalStateException.class, () -> order.confirm(T0), "未交付不能直接确认");

        order.accept(T0);
        Assertions.equals(OrderStatus.WAITING_HANDOVER, order.status(), "接单后应等待交付");
        Assertions.equals(Optional.of(T0), order.acceptedAt(), "接单应记录时间");
        Assertions.throwsException(IllegalStateException.class, () -> order.accept(T0), "重复接单应被拒绝");

        order.markHandover(T0);
        Assertions.equals(OrderStatus.WAITING_CONFIRMATION, order.status(), "交付后应等待买家确认");
        Assertions.throwsException(IllegalStateException.class,
                () -> order.cancel(OrderCancelReason.BUYER_CANCEL, "U002", "临时不想要了", T0),
                "交付之后不能取消");

        order.confirm(T0);
        Assertions.equals(OrderStatus.COMPLETED, order.status(), "确认后订单应完成");
        Assertions.isTrue(order.status().isTerminal(), "完成是终态");
        Assertions.equals(Optional.of(T0), order.completedAt(), "确认应记录时间");
        Assertions.throwsException(IllegalStateException.class, () -> order.confirm(T0), "重复确认应被拒绝");
    }

    public static void cancelReasonMustMatchActor() {
        Listing listing = newListing("L008", "U001");
        listing.approve();
        Order order = Order.create("O101", "U002", "U001", ListingSnapshot.capture(listing, "U002", T0), T0,
                T0.plus(DEADLINE_OFFSET));

        Assertions.throwsException(IllegalStateException.class,
                () -> order.cancel(OrderCancelReason.SELLER_REJECT, "U002", "", T0),
                "买家不能使用卖家原因");
        Assertions.throwsException(IllegalStateException.class,
                () -> order.cancel(OrderCancelReason.BUYER_CANCEL, "U009", "", T0),
                "订单之外的人不能取消订单");

        order.cancel(OrderCancelReason.SELLER_REJECT, "U001", "已经卖给别人了", T0);
        Assertions.equals(OrderStatus.CANCELLED, order.status(), "卖家拒绝后订单应取消");
        Assertions.equals(Optional.of(OrderCancelReason.SELLER_REJECT), order.cancelReason(), "应保存取消原因");
        Assertions.equals(Optional.of("U001"), order.cancelActorId(), "应保存取消操作者");
        Assertions.equals("已经卖给别人了", order.cancelDetail(), "应保存取消说明");
        Assertions.throwsException(IllegalStateException.class,
                () -> order.cancel(OrderCancelReason.BUYER_CANCEL, "U002", "再取消一次", T0),
                "已取消订单不能重复取消");
    }

    // ------------------------------------------------------------------
    // 快照不可变
    // ------------------------------------------------------------------

    public static void orderSnapshotIsImmutable() {
        Listing listing = newListing("L009", "U001");
        listing.approve();
        ListingSnapshot snapshot = ListingSnapshot.capture(listing, "U002", T0);
        Assertions.equals(1, snapshot.listingVersion(), "快照应固定下单时的内容版本");

        listing.withdraw();
        listing.applyContentEdit("改名后的教材", "其他", new BigDecimal("500.00"),
                ConditionGrade.LIKE_NEW, true, "有笔记", "南门");

        Assertions.equals("二手教材", snapshot.title(), "快照标题不应随后续修改变化");
        Assertions.equals("100.00", snapshot.price().toPlainString(), "快照价格不应随后续改价变化");
        Assertions.equals(ConditionGrade.GOOD, snapshot.condition(), "快照成色不应随后续修改变化");
        Assertions.equals("卖家声明无已知缺陷", snapshot.defectDisclosure(), "快照缺陷声明不应随后续修改变化");
        Assertions.equals(2, listing.version(), "商品自身版本已递增到 2");
        Assertions.notEquals(snapshot.title(), listing.title(), "商品标题已变化，快照仍保留旧值");
    }

    // ------------------------------------------------------------------
    // 账号能力与冻结
    // ------------------------------------------------------------------

    public static void userCapabilitiesAndFreezeRules() {
        CampusMember member = new CampusMember("U001", "stu001", "张小北", MemberKind.STUDENT);
        Assertions.isTrue(member.hasCapability(Capability.BUYER), "校园用户应具备买家能力");
        Assertions.isTrue(member.hasCapability(Capability.SELLER), "校园用户应具备卖家能力");
        Assertions.isFalse(member.hasCapability(Capability.ADMIN), "校园用户不应具备管理员能力");

        Assertions.isTrue(member.freeze(), "冻结应生效");
        Assertions.isTrue(member.isFrozen(), "冻结后状态应为已冻结");
        Assertions.isFalse(member.freeze(), "重复冻结不应再次改变状态");
        Assertions.isTrue(member.unfreeze(), "解冻应生效");
        Assertions.isFalse(member.isFrozen(), "解冻后状态应恢复正常");

        Administrator admin = new Administrator("U900", "admin", "系统管理员");
        Assertions.isTrue(admin.hasCapability(Capability.ADMIN), "管理员应具备管理员能力");
        Assertions.isFalse(admin.hasCapability(Capability.BUYER), "管理员不参与普通交易");
        Assertions.isFalse(admin.isFreezable(), "管理员账号不可冻结");
        Assertions.throwsException(IllegalStateException.class, () -> admin.freeze(), "冻结管理员应被拒绝");

        Assertions.throwsException(IllegalArgumentException.class,
                () -> new CampusMember("U002", "  ", "无名", MemberKind.TEACHER), "空登录名应被拒绝");
    }

    // ------------------------------------------------------------------
    // 评价
    // ------------------------------------------------------------------

    public static void reviewRatingBoundsAndHide() {
        Assertions.throwsException(IllegalArgumentException.class,
                () -> Review.create("R001", "O100", "U002", "U001", 0, "太差", T0), "评分 0 应被拒绝");
        Assertions.throwsException(IllegalArgumentException.class,
                () -> Review.create("R002", "O100", "U002", "U001", 6, "太好", T0), "评分 6 应被拒绝");
        Assertions.throwsException(IllegalArgumentException.class,
                () -> Review.create("R003", "O100", "U002", "U001", 5, "超".repeat(Texts.REVIEW_MAX + 1), T0),
                "评价内容超长应被拒绝");

        Review review = Review.create("R004", "O100", "U002", "U001", 5, "  书很新，笔记很少  ", T0);
        Assertions.equals(5, review.rating(), "评分应为 5");
        Assertions.equals("书很新，笔记很少", review.content(), "评价内容应去除两端空白");
        Assertions.isTrue(review.isVisible(), "新评价默认可见");

        review.hide();
        Assertions.isFalse(review.isVisible(), "隐藏后评价不可见");
        Assertions.equals("书很新，笔记很少", review.content(), "隐藏不应删除原文");
    }

    // ------------------------------------------------------------------

    private static Listing newListing(String id, String sellerId) {
        return Listing.publishNew(id, sellerId, "二手教材", "教材", new BigDecimal("100.00"),
                ConditionGrade.GOOD, false, "", "东门", T0);
    }

    private static Listing newListingWithPrice(String price) {
        return Listing.publishNew("L100", "U001", "测试商品", "其他", new BigDecimal(price),
                ConditionGrade.GOOD, false, "", "东门", T0);
    }
}

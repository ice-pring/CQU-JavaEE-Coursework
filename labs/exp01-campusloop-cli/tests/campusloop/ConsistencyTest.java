package campusloop.test;

import campusloop.domain.Listing;
import campusloop.domain.AuditAction;
import campusloop.domain.AuditEvent;
import campusloop.domain.ConditionGrade;
import campusloop.domain.ListingSnapshot;
import campusloop.domain.ListingStatus;
import campusloop.domain.Order;
import campusloop.domain.Review;
import campusloop.domain.TargetType;
import campusloop.repository.WorkCopy;
import campusloop.service.AuthorizationException;
import campusloop.service.dto.CheckItem;
import campusloop.service.dto.CheckReport;
import campusloop.service.dto.OrderView;
import campusloop.service.dto.PlatformSummary;

import java.time.Duration;
import java.time.Instant;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * T23：一致性检查在正常数据上全部通过，在故意异常的夹具上能定位到具体 ID，并且不修改历史。
 */
public final class ConsistencyTest {

    private ConsistencyTest() {
    }

    /** 正常闭环 + 一次取消之后，所有检查项都应通过，统计也应与操作一致。 */
    public static void t23ConsistencyCheckPassesOnNormalData() {
        TestFixture f = new TestFixture();

        String soldListing = f.approvedListing("成交商品", "100.00");
        OrderView completed = f.app().orderService().createOrder(f.buyer(), soldListing, true);
        f.app().orderService().accept(f.seller(), completed.id());
        f.app().orderService().markHandover(f.seller(), completed.id());
        f.app().orderService().confirm(f.buyer(), completed.id());
        f.app().reviewService().submit(f.buyer(), completed.id(), 5, "很满意");

        String cancelledListing = f.approvedListing("取消商品", "50.00");
        OrderView cancelled = f.app().orderService().createOrder(f.outsider(), cancelledListing, true);
        f.app().orderService().cancel(f.outsider(), cancelled.id(), "改主意了");

        CheckReport report = f.app().consistencyService().check(f.admin());
        List<String> failures = report.failures().stream().map(CheckItem::describe).toList();
        Assertions.isTrue(report.allPassed(), "正常数据的一致性检查应全部通过，实际失败项：" + failures);
        Assertions.isTrue(report.items().size() >= 10, "检查项数量应覆盖主要不变量，实际：" + report.items().size());

        PlatformSummary summary = report.summary();
        Assertions.equals(1, summary.completedOrders(), "完成订单数为 1");
        Assertions.equals("100.00", summary.completedAmountText(), "成交金额按完成订单的快照价格求和");
        Assertions.equals(1, summary.cancelledOrders(), "取消订单数为 1");
        Assertions.equals(1, summary.soldListings(), "已售商品数为 1");
        Assertions.equals(1, summary.availableListings(), "被取消的商品回到可售");
        Assertions.equals(1, summary.visibleReviews(), "可见评价数为 1");
        Assertions.equals(1, summary.reviews(), "评价总数为 1");
    }

    /** 普通用户不能执行一致性检查。 */
    public static void t23ConsistencyRequiresAdmin() {
        TestFixture f = new TestFixture();
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().consistencyService().check(f.buyer()), "普通用户不能执行一致性检查");
        Assertions.throwsException(AuthorizationException.class,
                () -> f.app().consistencyService().check(null), "未登录不能执行一致性检查");
    }

    /**
     * 故意构造三处异常：同一商品有两个未终结订单、已预订商品绑定了不存在的订单、未完成订单上有评价。
     * 检查必须定位到具体 ID，并且不修改任何历史数据。
     */
    public static void t23ConsistencyCheckFindsDeliberateAnomalies() {
        TestFixture f = new TestFixture();
        String normal = f.approvedListing("正常商品", "100.00");
        String orphan = f.approvedListing("异常绑定商品", "80.00");

        CheckReport before = f.app().consistencyService().check(f.admin());
        Assertions.isTrue(before.allPassed(), "构造异常之前应全部通过");
        int eventsBefore = f.app().auditService().eventCount();
        Instant now = TestFixture.CLOCK.instant();

        // 直接写入工作副本，绕过服务层校验来制造不一致的数据（只用于测试）
        WorkCopy work = f.app().store().beginWorkCopy();
        Listing normalListing = work.listing(normal).orElseThrow();
        normalListing.reserve("O700");
        work.saveListing(normalListing);
        ListingSnapshot forOutsider = ListingSnapshot.capture(normalListing, f.outsiderId(), now);
        work.saveOrder(Order.create("O700", f.outsiderId(), f.sellerId(), forOutsider, now,
                now.plus(Duration.ofMinutes(10))));
        ListingSnapshot forBuyer = ListingSnapshot.capture(normalListing, f.buyerId(), now);
        work.saveOrder(Order.create("O701", f.buyerId(), f.sellerId(), forBuyer, now,
                now.plus(Duration.ofMinutes(10))));

        Listing orphanListing = work.listing(orphan).orElseThrow();
        orphanListing.reserve("O999");
        work.saveListing(orphanListing);

        work.saveReview(Review.create("R999", "O700", f.outsiderId(), f.sellerId(), 5, "订单还没完成", now));
        f.app().store().commit(work);

        CheckReport after = f.app().consistencyService().check(f.admin());
        Set<String> failedCodes = after.failures().stream().map(CheckItem::code).collect(Collectors.toSet());
        Assertions.isTrue(failedCodes.contains("C02"),
                "应发现同一商品存在多个未终结订单，实际失败项：" + failedCodes);
        Assertions.isTrue(failedCodes.contains("C03"),
                "应发现已预订商品绑定了不存在的订单，实际失败项：" + failedCodes);
        Assertions.isTrue(failedCodes.contains("C09"),
                "应发现未完成订单上有评价，实际失败项：" + failedCodes);
        Assertions.isFalse(after.allPassed(), "存在异常时检查不应全部通过");

        CheckItem c02 = after.failures().stream()
                .filter(item -> item.code().equals("C02"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("应有 C02 失败项"));
        Assertions.isTrue(c02.reason().contains(normal), "失败原因应定位到具体商品 ID");
        Assertions.isTrue(c02.relatedIds().contains(normal), "失败项应给出关联商品 ID");

        CheckItem c03 = after.failures().stream()
                .filter(item -> item.code().equals("C03"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("应有 C03 失败项"));
        Assertions.isTrue(c03.reason().contains(orphan), "失败原因应定位到具体商品 ID");

        // 检查只报告，不修改历史
        Assertions.equals(eventsBefore, f.app().auditService().eventCount(), "检查过程不产生事件");
        Assertions.equals(ListingStatus.RESERVED,
                f.app().store().listings().findById(normal).orElseThrow().status(), "检查不会修改商品状态");
        Assertions.equals(2, f.app().store().orders().count(), "检查不会新增或删除订单");
        Assertions.equals(1, f.app().store().reviews().count(), "检查不会删除评价");
    }

    /** 商品尚无订单时也要检查所属卖家，不能因为订单外键正确而漏掉孤立商品。 */
    public static void t23DetectsOrphanListingSeller() {
        TestFixture f = new TestFixture();
        WorkCopy work = f.app().store().beginWorkCopy();
        work.saveListing(Listing.publishNew("L950", "U999", "不存在的卖家商品", "测试类别",
                new BigDecimal("100.00"), ConditionGrade.GOOD, false, "", "东门", TestFixture.CLOCK.instant()));
        f.app().store().commit(work);

        CheckReport report = f.app().consistencyService().check(f.admin());
        CheckItem c01 = report.failures().stream().filter(item -> item.code().equals("C01")).findFirst()
                .orElseThrow(() -> new AssertionError("必须发现商品的孤立卖家外键"));
        Assertions.isTrue(c01.reason().contains("L950") && c01.reason().contains("U999"),
                "错误原因定位到商品与不存在的卖家");
        Assertions.equals(1, report.failures().size(), "此夹具只有商品卖家外键异常，其余检查通过");
    }

    /** 已完成订单必须对应已售商品，双重成交即使商品被误改为可售也不能漏报。 */
    public static void t23DetectsCompletedOrdersOnUnsoldAndDuplicatedListings() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("成交商品", "100.00");
        OrderView original = f.app().orderService().createOrder(f.buyer(), listingId, true);
        f.app().orderService().accept(f.seller(), original.id());
        f.app().orderService().markHandover(f.seller(), original.id());
        f.app().orderService().confirm(f.buyer(), original.id());
        Instant now = TestFixture.CLOCK.instant();

        WorkCopy mismatch = f.app().store().beginWorkCopy();
        Listing wronglyAvailable = Listing.publishNew(listingId, f.sellerId(), "成交商品", "测试类别",
                new BigDecimal("100.00"), ConditionGrade.GOOD, false, "", "东门", now);
        wronglyAvailable.approve();
        mismatch.saveListing(wronglyAvailable);
        f.app().store().commit(mismatch);
        CheckReport oneCompleted = f.app().consistencyService().check(f.admin());
        Assertions.isTrue(oneCompleted.failures().stream().anyMatch(item -> item.code().equals("C05")
                        && item.reason().contains(listingId) && item.reason().contains("可售")),
                "商品存在一笔已完成订单却为可售时必须失败");

        WorkCopy duplicate = f.app().store().beginWorkCopy();
        ListingSnapshot snapshot = ListingSnapshot.capture(wronglyAvailable, f.outsiderId(), now);
        Order second = Order.create("O950", f.outsiderId(), f.sellerId(), snapshot, now, now.plusSeconds(600));
        second.accept(now);
        second.markHandover(now);
        second.confirm(now);
        duplicate.saveOrder(second);
        duplicate.appendEvent(now, f.outsiderId(), AuditAction.CONFIRM_RECEIPT, TargetType.ORDER,
                second.id(), listingId, second.id(), "等待买家确认", "已完成", "异常夹具的完成事件", 1);
        f.app().store().commit(duplicate);

        CheckReport twoCompleted = f.app().consistencyService().check(f.admin());
        Assertions.isTrue(twoCompleted.failures().stream().anyMatch(item -> item.code().equals("C05")
                        && item.reason().contains("2 个已完成订单") && item.reason().contains("O950")),
                "商品为可售也不能遗漏两个已完成订单");
    }

    /** 审计的缺失外键、错误版本与重复序号必须被定位，检查不能修正被构造的异常。 */
    public static void t23DetectsInvalidAuditReferencesVersionsAndSequence() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("正常商品", "100.00");
        WorkCopy work = f.app().store().beginWorkCopy();
        Instant now = TestFixture.CLOCK.instant();
        work.appendEvent(now, "U999", AuditAction.APPROVE_LISTING, TargetType.LISTING,
                "L999", "L999", null, "待审核", "可售", "外键异常夹具", 1);
        work.appendEvent(now, AuditEvent.SYSTEM_ACTOR, AuditAction.APPROVE_LISTING, TargetType.LISTING,
                listingId, listingId, null, "待审核", "可售", "版本异常夹具", 2);
        // 模拟序号被破坏，正常公开写入方法不会生成这种数据；只用于检查器的异常夹具。
        try {
            var field = WorkCopy.class.getDeclaredField("eventSequence");
            field.setAccessible(true);
            field.setLong(work, work.eventCount() - 1L);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("无法构造重复审计序号夹具", error);
        }
        work.appendEvent(now, AuditEvent.SYSTEM_ACTOR, AuditAction.APPROVE_LISTING, TargetType.LISTING,
                listingId, listingId, null, "待审核", "可售", "重复序号夹具", 1);
        f.app().store().commit(work);
        int eventsBefore = f.app().auditService().eventCount();

        CheckReport report = f.app().consistencyService().check(f.admin());
        CheckItem c12 = report.failures().stream().filter(item -> item.code().equals("C12")).findFirst()
                .orElseThrow(() -> new AssertionError("必须发现审计引用、版本与序号异常"));
        Assertions.isTrue(c12.reason().contains("U999") && c12.reason().contains("L999"),
                "事件错误定位到操作者与目标外键");
        Assertions.isTrue(c12.reason().contains("事件版本 2") && c12.reason().contains("序号应为"),
                "必须报告错误版本与重复序号");
        Assertions.isTrue(c12.relatedIds().contains("事件#"), "异常审计可定位到具体事件序号");
        Assertions.equals(eventsBefore, f.app().auditService().eventCount(), "检查不修复或删除异常事件");
    }
}

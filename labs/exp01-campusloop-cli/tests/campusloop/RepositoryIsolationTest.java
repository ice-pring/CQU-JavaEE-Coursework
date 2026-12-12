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
import campusloop.domain.OrderStatus;
import campusloop.domain.Review;
import campusloop.repository.DataStore;
import campusloop.repository.WorkCopy;

import java.math.BigDecimal;
import java.time.Instant;

/** 单线程存储边界回归：读取、查询谓词和已提交副本的引用不能直接修改主状态。 */
public final class RepositoryIsolationTest {

    private static final Instant NOW = Instant.parse("2026-10-13T04:00:00Z");

    private RepositoryIsolationTest() {
    }

    /** 四类实体的按 ID 读取和集合读取都必须返回独立对象。 */
    public static void r01ReadEntitiesAreDetached() {
        DataStore store = seededStore();
        store.users().findById("U001").orElseThrow().freeze();
        store.listings().findById("L001").orElseThrow().approve();
        store.orders().findById("O001").orElseThrow().accept(NOW);
        store.reviews().findById("R001").orElseThrow().hide();
        assertOriginalState(store);

        store.users().findAll().get(0).freeze();
        store.listings().findAll().get(0).approve();
        store.orders().findAll().get(0).accept(NOW);
        store.reviews().findAll().get(0).hide();
        assertOriginalState(store);
        Assertions.throwsException(UnsupportedOperationException.class,
                () -> store.listings().findAll().clear(), "读取集合本身也不可修改");
    }

    /** 调用方提供的 Predicate 必须只接触独立实体，不能成为隐蔽的写入入口。 */
    public static void r02QueryPredicatesCannotChangeState() {
        DataStore store = seededStore();
        store.users().findAllBy(user -> { user.freeze(); return true; });
        store.listings().findFirst(listing -> {
            if (listing.id().equals("L001")) {
                listing.approve();
                return true;
            }
            return false;
        });
        store.orders().findAllBy(order -> {
            if (order.status() == OrderStatus.REQUESTED) {
                order.accept(NOW);
            }
            return true;
        });
        store.reviews().findFirst(review -> { review.hide(); return true; });
        assertOriginalState(store);
    }

    /** 提交不共享工作实体；保留的对象与仓储引用都不能改已提交状态，旧副本不能再次提交。 */
    public static void r03CommittedWorkCopyCannotChangeState() {
        DataStore store = seededStore();
        WorkCopy work = store.beginWorkCopy();
        Listing retained = work.listing("L001").orElseThrow();
        store.commit(work);
        retained.approve();
        work.user("U001").orElseThrow().freeze();
        work.order("O001").orElseThrow().accept(NOW);
        work.review("R001").orElseThrow().hide();
        work.saveUser(new CampusMember("U003", "later", "后来用户", MemberKind.STUDENT));
        assertOriginalState(store);
        Assertions.equals(2, store.users().count(), "提交后继续写副本不会新增主存储用户");
        Assertions.throwsException(IllegalStateException.class, () -> store.commit(work),
                "工作副本只能提交一次，不能把旧状态重新覆盖回来");
        assertOriginalState(store);
    }

    /** 工作读取仍可修改，成功提交能生效；提交失败时四类实体保持原样。 */
    public static void r04WorkCopyMutationsCommitOnlyOnSuccess() {
        DataStore store = seededStore();
        WorkCopy work = store.beginWorkCopy();
        work.user("U001").orElseThrow().freeze();
        work.listing("L001").orElseThrow().approve();
        work.order("O001").orElseThrow().accept(NOW);
        work.review("R001").orElseThrow().hide();
        assertOriginalState(store);
        store.setCommitInterceptor(() -> { throw new IllegalStateException("模拟提交失败"); });
        Assertions.throwsException(IllegalStateException.class, () -> store.commit(work), "提交失败应传播");
        assertOriginalState(store);
        store.clearCommitInterceptor();
        store.commit(work);
        Assertions.isTrue(store.users().findById("U001").orElseThrow().isFrozen(), "成功提交用户变更");
        Assertions.equals(ListingStatus.AVAILABLE, store.listings().findById("L001").orElseThrow().status(),
                "成功提交商品变更");
        Assertions.equals(OrderStatus.WAITING_HANDOVER, store.orders().findById("O001").orElseThrow().status(),
                "成功提交订单变更");
        Assertions.isFalse(store.reviews().findById("R001").orElseThrow().isVisible(), "成功提交评价变更");
    }

    /** 启动初始化的账号可能不经过 ID 序号，后续生成不能覆盖任何已有账号。 */
    public static void r05GeneratedUserIdSkipsExistingAccounts() {
        DataStore store = new DataStore();
        WorkCopy startup = store.beginWorkCopy();
        startup.saveUser(new Administrator("U900", "admin", "系统管理员"));
        store.commit(startup);
        WorkCopy work = store.beginWorkCopy();
        for (int sequence = 1; sequence < 900; sequence++) {
            work.nextUserId();
        }
        String userId = work.nextUserId();
        Assertions.equals("U901", userId, "生成到 U900 时跳过启动已占用的管理员 ID");
        work.saveUser(new CampusMember(userId, "new-user", "新用户", MemberKind.STUDENT));
        store.commit(work);
        Assertions.isTrue(store.users().findById("U900").orElseThrow().hasCapability(Capability.ADMIN),
                "新账号没有覆盖管理员");
        Assertions.equals(2, store.users().count(), "成功增加一个账号");
    }

    private static DataStore seededStore() {
        DataStore store = new DataStore();
        WorkCopy work = store.beginWorkCopy();
        work.saveUser(new CampusMember("U001", "seller", "卖家", MemberKind.STUDENT));
        work.saveUser(new CampusMember("U002", "buyer", "买家", MemberKind.STUDENT));
        work.saveListing(listing("L001"));

        Listing reserved = listing("L002");
        reserved.approve();
        Order requested = order("O001", reserved);
        reserved.reserve(requested.id());
        work.saveListing(reserved);
        work.saveOrder(requested);

        Listing sold = listing("L003");
        sold.approve();
        Order completed = order("O002", sold);
        sold.reserve(completed.id());
        completed.accept(NOW);
        completed.markHandover(NOW);
        completed.confirm(NOW);
        sold.markSold();
        work.saveListing(sold);
        work.saveOrder(completed);
        work.saveReview(Review.create("R001", completed.id(), "U002", "U001", 5, "如实描述", NOW));
        store.commit(work);
        return store;
    }

    private static Listing listing(String id) {
        return Listing.publishNew(id, "U001", "测试商品", "教材", new BigDecimal("10.00"),
                ConditionGrade.GOOD, false, "", "东门", NOW);
    }

    private static Order order(String id, Listing listing) {
        return Order.create(id, "U002", "U001", ListingSnapshot.capture(listing, "U002", NOW),
                NOW, NOW.plusSeconds(600));
    }

    private static void assertOriginalState(DataStore store) {
        Assertions.isFalse(store.users().findById("U001").orElseThrow().isFrozen(), "主状态账号保持正常");
        Assertions.equals(ListingStatus.PENDING_REVIEW,
                store.listings().findById("L001").orElseThrow().status(), "主状态商品保持待审核");
        Assertions.equals(OrderStatus.REQUESTED,
                store.orders().findById("O001").orElseThrow().status(), "主状态订单保持等待接单");
        Assertions.isTrue(store.reviews().findById("R001").orElseThrow().isVisible(), "主状态评价保持可见");
        Assertions.equals(0, store.eventCount(), "直接修改独立对象不会新增主状态事件");
    }
}

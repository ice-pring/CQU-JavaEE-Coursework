package campusloop.test;

import campusloop.domain.Administrator;
import campusloop.domain.ConditionGrade;
import campusloop.domain.MemberKind;
import campusloop.repository.WorkCopy;
import campusloop.service.AuthenticatedSession;
import campusloop.service.CampusLoopApp;
import campusloop.service.OrderService;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

/**
 * 服务层测试夹具：固定时钟 + 1 个管理员 + 3 个校园用户（卖家、买家、旁观者）。
 *
 * <p>管理员不能通过普通注册创建，因此夹具与真实系统的启动初始化一样，直接写入存储并留下审计事件说明来源。
 */
public final class TestFixture {

    /** 固定时钟，让所有时间可复现。 */
    public static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-13T04:00:00Z"),
            ZoneId.of("Asia/Shanghai"));

    public static final String ADMIN_ID = "U900";

    /** 夹具账号口令。 */
    public static final String PASSWORD = "test123";

    private final CampusLoopApp app;
    private final String sellerId;
    private final String buyerId;
    private final String outsiderId;

    public TestFixture() {
        this(CLOCK, OrderService.DEFAULT_ORDER_TIMEOUT);
    }

    /**
     * 使用指定时钟与预约时限构造夹具，用于验证预约超时这类由时间驱动的行为。
     *
     * <p>默认构造器使用固定时钟，因此绝大多数测试的时间是稳定可复现的。
     */
    public TestFixture(Clock clock, Duration orderTimeout) {
        this.app = CampusLoopApp.createDemo(clock, orderTimeout);
        WorkCopy work = app.store().beginWorkCopy();
        Administrator admin = new Administrator(ADMIN_ID, "admin", "测试管理员");
        work.saveUser(admin);
        work.saveCredential(ADMIN_ID, app.passwordHasher().hash(PASSWORD));
        app.store().commit(work);
        this.sellerId = app.userService().register("seller01", PASSWORD, "卖家小张", MemberKind.STUDENT).id();
        this.buyerId = app.userService().register("buyer01", PASSWORD, "买家小李", MemberKind.STUDENT).id();
        this.outsiderId = app.userService().register("other01", PASSWORD, "旁观者小王", MemberKind.STUDENT).id();
    }

    public CampusLoopApp app() {
        return app;
    }

    public String adminId() {
        return ADMIN_ID;
    }

    public String sellerId() {
        return sellerId;
    }

    public String buyerId() {
        return buyerId;
    }

    public String outsiderId() {
        return outsiderId;
    }

    public AuthenticatedSession admin() {
        return app.userService().demoLoginAs(ADMIN_ID);
    }

    public AuthenticatedSession seller() {
        return app.userService().demoLoginAs(sellerId);
    }

    public AuthenticatedSession buyer() {
        return app.userService().demoLoginAs(buyerId);
    }

    public AuthenticatedSession outsider() {
        return app.userService().demoLoginAs(outsiderId);
    }

    /** 卖家发布一件商品，返回商品 ID（保持待审核）。 */
    public String pendingListing(String title, String price) {
        return app.listingService().publish(seller(), title, "测试类别", price,
                ConditionGrade.GOOD, false, "", "东门").id();
    }

    /** 卖家发布并由管理员审核通过，返回商品 ID（可售）。 */
    public String approvedListing(String title, String price) {
        return approvedListing(title, "测试类别", price, ConditionGrade.GOOD, "东门");
    }

    /** 卖家发布指定类别、成色与交接地点的商品并审核通过，返回商品 ID。 */
    public String approvedListing(String title, String category, String price,
                                 ConditionGrade condition, String pickupPoint) {
        String listingId = app.listingService().publish(seller(), title, category, price,
                condition, false, "", pickupPoint).id();
        app.listingService().approve(admin(), listingId);
        return listingId;
    }
}

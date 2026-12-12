package campusloop.demo;

import campusloop.service.AuthenticatedSession;
import campusloop.service.CampusLoopApp;

/** 可选导览场景：完全通过真实服务创建成交、履约中与取消三种交易。普通 --demo 不装载这些交易。 */
public final class DemoScenario {
    private DemoScenario() { }

    public record Result(AuthenticatedSession buyer, AuthenticatedSession seller,
                         String completedOrder, String pendingOrder, String cancelledOrder) { }

    public static Result create(CampusLoopApp app) {
        if (!app.isDemoMode()) { throw new IllegalStateException("导览场景只能用于演示模式"); }
        AuthenticatedSession seller = app.userService().demoLoginAs("U001");
        AuthenticatedSession buyer = app.userService().demoLoginAs("U002");
        AuthenticatedSession third = app.userService().demoLoginAs("U003");
        AuthenticatedSession fourth = app.userService().demoLoginAs("U004");
        String completed = app.orderService().createOrder(buyer, "L001", true).id();
        app.orderService().accept(seller, completed);
        app.orderService().markHandover(seller, completed);
        app.orderService().confirm(buyer, completed);
        app.reviewService().submit(buyer, completed, 5, "交接顺利，商品与声明一致。");
        String pending = app.orderService().createOrder(fourth, "L003", true).id();
        app.orderService().accept(buyer, pending);
        String cancelled = app.orderService().createOrder(third, "L004", true).id();
        app.orderService().cancel(third, cancelled, "交接时间不合适，本次取消预约。");
        return new Result(buyer, seller, completed, pending, cancelled);
    }
}

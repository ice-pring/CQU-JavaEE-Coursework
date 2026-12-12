package campusloop.test;

import campusloop.Main;
import campusloop.demo.DemoData;
import campusloop.domain.ConditionGrade;
import campusloop.domain.MemberKind;
import campusloop.domain.OrderStatus;
import campusloop.service.AuthorizationException;
import campusloop.service.AuthenticatedSession;
import campusloop.service.CampusLoopApp;
import campusloop.service.OrderService;
import campusloop.ui.ConsoleIO;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;

/** 覆盖普通启动、演示服务开关、跨实例会话和命令行错误的回归测试。 */
public final class StartupTest {
    private StartupTest() { }

    public static void normalApplicationCompletesTradeWithoutDemo() {
        CampusLoopApp app = CampusLoopApp.createInitialized(TestFixture.CLOCK,
                OrderService.DEFAULT_ORDER_TIMEOUT, "admin-test123");
        AuthenticatedSession admin = app.userService().login("admin", "admin-test123");
        app.userService().register("seller", "seller123", "卖家", MemberKind.STUDENT);
        app.userService().register("buyer", "buyer123", "买家", MemberKind.STUDENT);
        AuthenticatedSession seller = app.userService().login("seller", "seller123");
        AuthenticatedSession buyer = app.userService().login("buyer", "buyer123");
        String listing = app.listingService().publish(seller, "普通模式教材", "教材", "30.00",
                ConditionGrade.GOOD, false, "", "图书馆").id();
        app.listingService().approve(admin, listing);
        String order = app.orderService().createOrder(buyer, listing, true).id();
        app.orderService().accept(seller, order);
        app.orderService().markHandover(seller, order);
        app.orderService().confirm(buyer, order);
        app.reviewService().submit(buyer, order, 5, "普通模式正常成交");
        Assertions.equals(OrderStatus.COMPLETED, app.orderService().detail(buyer, order).status(),
                "普通模式必须能完成审核和交易");
        Assertions.equals(1, app.store().reviews().count(), "普通模式应能评价");
        Assertions.isTrue(app.consistencyService().check(admin).allPassed(), "普通模式数据应一致");
    }

    public static void normalModeRejectsDemoLoginAndSeeding() {
        CampusLoopApp app = CampusLoopApp.createInitialized(TestFixture.CLOCK,
                OrderService.DEFAULT_ORDER_TIMEOUT, "admin-test123");
        Assertions.throwsException(AuthorizationException.class,
                () -> app.userService().demoLoginAs(CampusLoopApp.ADMINISTRATOR_ID),
                "正常实例绕过菜单也不能快捷登录管理员");
        Assertions.throwsException(IllegalStateException.class, () -> DemoData.seed(app),
                "不能给普通实例注入演示数据");
        Assertions.equals(1, app.store().users().count(), "拒绝后不能残留演示账号");
        Assertions.throwsException(AuthorizationException.class,
                () -> app.userService().login("admin", DemoData.PASSWORD),
                "普通管理员不能使用默认演示口令");
    }

    public static void sessionsCannotCrossApplicationInstances() {
        CampusLoopApp first = CampusLoopApp.createInitialized(TestFixture.CLOCK,
                OrderService.DEFAULT_ORDER_TIMEOUT, "first123");
        CampusLoopApp second = CampusLoopApp.createInitialized(TestFixture.CLOCK,
                OrderService.DEFAULT_ORDER_TIMEOUT, "second123");
        AuthenticatedSession firstAdmin = first.userService().login("admin", "first123");
        String member = second.userService().register("member", "member123", "用户", MemberKind.STUDENT).id();
        int events = second.store().eventCount();
        Assertions.throwsException(AuthorizationException.class,
                () -> second.userService().listUsers(firstAdmin), "跨实例读取必须拒绝");
        Assertions.throwsException(AuthorizationException.class,
                () -> second.userService().freeze(firstAdmin, member), "跨实例写入必须拒绝");
        Assertions.equals(events, second.store().eventCount(), "越权不能增加事件");
        Assertions.isFalse(second.store().users().findById(member).orElseThrow().isFrozen(),
                "越权不能冻结同ID实例中的用户");
    }

    public static void invalidArgumentsReturnFailure() {
        for (String[] arguments : new String[][] {
                {"--timeout"}, {"--timeout", "abc"}, {"--timeout", "-1"},
                {"--timeout", "2147483648"}, {"--unknown"}}) {
            CapturedRun result = run(arguments, "");
            Assertions.equals(2, result.exitCode(), "非法参数必须返回非0");
            Assertions.isTrue(result.output().contains("[失败]"), "非法参数应给明确提示");
            Assertions.isFalse(result.output().contains("  初始化管理员" + System.lineSeparator()), "非法参数不能启动业务");
        }
    }

    public static void helpAndBootstrapCancellationExitCleanly() {
        CapturedRun help = run(new String[] {"--help"}, "");
        Assertions.equals(0, help.exitCode(), "帮助正常退出");
        Assertions.isTrue(help.output().contains("用法："), "应显示用法");
        CapturedRun cancelled = run(new String[0], "");
        Assertions.equals(0, cancelled.exitCode(), "EOF取消初始化正常退出");
        Assertions.isTrue(cancelled.output().contains("已取消启动"), "应明确初始化未完成");
        Assertions.isFalse(cancelled.output().contains("管理员已初始化"), "不能误报初始化成功");
    }

    public static void bootstrapRetriesAndPasswordIsNotPrinted() {
        CapturedRun result = run(new String[0], "short\nfirst123\nwrong123\nsecond123\nsecond123\n0\n");
        Assertions.equals(0, result.exitCode(), "设置成功后可正常退出");
        Assertions.isTrue(result.output().contains("密码长度不能少于"), "应拒绝短口令");
        Assertions.isTrue(result.output().contains("两次口令不一致"), "应拒绝不一致确认");
        Assertions.isTrue(result.output().contains("管理员已初始化"), "重试后应初始化成功");
        Assertions.isTrue(result.output().contains("已退出 CampusLoop"), "应进入正常控制台并退出");
        Assertions.isFalse(result.output().contains("second123"), "程序输出不能打印口令");
    }

    private static CapturedRun run(String[] arguments, String input) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ConsoleIO io = new ConsoleIO(new BufferedReader(new StringReader(input)),
                new PrintStream(output, true, StandardCharsets.UTF_8));
        int exitCode = Main.run(arguments, io);
        return new CapturedRun(exitCode, output.toString(StandardCharsets.UTF_8));
    }

    private record CapturedRun(int exitCode, String output) { }
}

package campusloop.test;

import campusloop.demo.DemoData;
import campusloop.domain.ConditionGrade;
import campusloop.domain.ListingStatus;
import campusloop.domain.OrderCancelReason;
import campusloop.domain.OrderStatus;
import campusloop.service.CampusLoopApp;
import campusloop.ui.ConsoleApp;
import campusloop.ui.ConsoleIO;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

/**
 * T24 与 PLAN 8 的「完整命令行流程」：通过注入输入流与输出流直接驱动 {@link ConsoleApp}，
 * 因此空输入、EOF、非法编号、未知 ID、分页、中文与整条闭环都是**自动化**验证的，不依赖手工操作。
 */
public final class ConsoleBehaviorTest {

    private ConsoleBehaviorTest() {
    }

    /** 一段可复用的控制台：给定输入文本，收集输出文本。 */
    private static final class ScriptedConsole {

        private final ConsoleApp application;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        private ScriptedConsole(CampusLoopApp campusLoopApp, String input, boolean demoMode) {
            ConsoleIO io = new ConsoleIO(new BufferedReader(new StringReader(input)),
                    new PrintStream(bytes, true, StandardCharsets.UTF_8));
            this.application = new ConsoleApp(campusLoopApp, io, demoMode);
        }

        private void run() {
            application.run();
        }

        private String output() {
            return bytes.toString(StandardCharsets.UTF_8);
        }
    }

    private static String lines(String... values) {
        return String.join("\n", values) + "\n";
    }

    /** 空输入（输入流结束）应正常退出，不抛异常、不打印堆栈。 */
    public static void t24EndOfInputExitsGracefully() {
        CampusLoopApp app = CampusLoopApp.createFresh(TestFixture.CLOCK);
        ScriptedConsole console = new ScriptedConsole(app, "", false);
        console.run();
        String output = console.output();
        Assertions.isTrue(output.contains("已退出 CampusLoop"), "输入结束时应打印退出说明");
        Assertions.isFalse(output.contains("Exception"), "正常退出不应出现异常信息");
        Assertions.isFalse(output.contains("at campusloop"), "不应打印 Java 堆栈");
    }

    /** 非法编号给出可操作的提示并继续询问，之后仍能正常退出。 */
    public static void t24InvalidChoiceIsReportedAndSessionContinues() {
        CampusLoopApp app = CampusLoopApp.createFresh(TestFixture.CLOCK);
        ScriptedConsole console = new ScriptedConsole(app, lines("abc", "99", "0"), false);
        console.run();
        String output = console.output();
        Assertions.isTrue(output.contains("不是有效编号"), "非数字编号应给出提示");
        Assertions.isTrue(output.contains("请输入 0 到"), "越界编号应给出范围提示");
        Assertions.isTrue(output.contains("已退出 CampusLoop"), "提示后仍应能正常退出");
    }

    /** 未知的演示账号只给短信息，不打印堆栈；没有订单时也有明确提示。 */
    public static void t24UnknownIdsAreReportedWithoutStackTrace() {
        CampusLoopApp emptyApp = CampusLoopApp.createDemo(TestFixture.CLOCK);
        ScriptedConsole guest = new ScriptedConsole(emptyApp, lines("4", "U999", "0"), true);
        guest.run();
        String output = guest.output();
        Assertions.isTrue(output.contains("演示账号 U999 不存在"), "未知演示账号应给出明确提示：" + output);
        Assertions.isFalse(output.contains("at campusloop"), "不应打印 Java 堆栈");

        TestFixture f = new TestFixture();
        ScriptedConsole member = new ScriptedConsole(f.app(), lines("4", f.buyerId(), "2", "0", "0"), true);
        member.run();
        Assertions.isTrue(member.output().contains("你还没有参与任何订单"), "没有订单时应给出明确提示而不是异常");
    }

    /** 结果超过一页时分页显示，并能继续浏览下一页。 */
    public static void t24LongListsArePaged() {
        TestFixture f = new TestFixture();
        for (int index = 0; index < 12; index++) {
            f.approvedListing("商品" + index, "测试类别", String.valueOf(10 + index),
                    ConditionGrade.GOOD, "东门");
        }
        String script = lines("3", "", "", "", "1", "n", "", "1", "", "0", "0");
        ScriptedConsole console = new ScriptedConsole(f.app(), script, false);
        console.run();
        String output = console.output();

        Assertions.isTrue(output.contains("本页 8 条，剩余 4 条"), "超过一页时应分页提示：" + output);
        Assertions.isTrue(output.contains("商品11"), "翻页后应能看到第 12 项（商品11）");
        Assertions.isTrue(output.contains("总分"), "匹配结果应展示总分与分项贡献");
    }

    /** 中文与字段行展示可用。 */
    public static void t24ChineseLabelsAndDetailFieldsAreReadable() {
        TestFixture f = new TestFixture();
        String listingId = f.approvedListing("中文标题测试", "88.80");
        String script = lines("3", "", "", "中文标题测试", "1", "n", "", "1", "1", "0", "0");
        ScriptedConsole console = new ScriptedConsole(f.app(), script, false);
        console.run();
        String output = console.output();

        Assertions.isTrue(output.contains("中文标题测试"), "应正确显示中文标题");
        Assertions.isTrue(output.contains("商品详情：" + listingId), "应显示商品详情标题行");
        Assertions.isTrue(output.contains("缺陷声明：卖家声明无已知缺陷"), "详情应包含缺陷声明行");
        Assertions.isTrue(output.contains("内容版本：v1"), "详情应包含内容版本");
        Assertions.isTrue(output.contains("成色"), "详情应包含成色字段");
    }

    public static void eofDuringCancelDoesNotChangeOrder() {
        TestFixture fixture = new TestFixture();
        String listing = fixture.approvedListing("取消EOF测试", "10.00");
        String order = fixture.app().orderService().createOrder(fixture.buyer(), listing, true).id();
        int events = fixture.app().store().eventCount();
        ScriptedConsole console = new ScriptedConsole(fixture.app(),
                lines("4", fixture.buyerId(), "2", "1", "1"), true);
        console.run();
        Assertions.isTrue(console.output().contains("取消说明"), "应实际进入取消表单");
        Assertions.equals(OrderStatus.REQUESTED, fixture.app().orderService().detail(fixture.buyer(), order).status(),
                "未输入取消说明就EOF不能提交取消");
        Assertions.equals(events, fixture.app().store().eventCount(), "EOF不产生成功事件");
    }

    public static void eofDuringEditDoesNotSavePartialForm() {
        TestFixture fixture = new TestFixture();
        String listing = fixture.approvedListing("编辑EOF测试", "10.00");
        fixture.app().listingService().withdraw(fixture.seller(), listing);
        int events = fixture.app().store().eventCount();
        ScriptedConsole console = new ScriptedConsole(fixture.app(),
                lines("4", fixture.sellerId(), "3", "2", "1", "1", "新标题", "", "", "0", "n"), true);
        console.run();
        Assertions.isTrue(console.output().contains("交接地点（原："), "应读到编辑表单的最后一项");
        Assertions.equals("编辑EOF测试", fixture.app().listingService().detail(listing).title(),
                "最后一项EOF不能提交前面已输入的内容");
        Assertions.equals(1, fixture.app().listingService().detail(listing).version(), "内容版本不增加");
        Assertions.equals(events, fixture.app().store().eventCount(), "EOF不产生编辑事件");
    }

    /** P2 预约超时：时限为 0 时，下单后回到菜单即被自动释放（清理发生在命令入口）。 */
    public static void expiredOrdersAreCleanedAtMenuEntry() {
        CampusLoopApp app = CampusLoopApp.createDemo(TestFixture.CLOCK, Duration.ZERO);
        DemoData.seed(app);
        String script = String.join("\n", List.of(
                "4", "U004",
                "1",
                "生活用品", "", "书桌", "1", "n", "", "1",
                "1", "y",
                "0", "0", "0")) + "\n";

        ScriptedConsole console = new ScriptedConsole(app, script, true);
        console.run();
        String output = console.output();

        Assertions.isTrue(output.contains("已自动释放"), "下次进入菜单时应提示已自动释放：" + output);
        Assertions.equals(1, app.store().orders().count(), "只应有一条订单");
        Assertions.equals(OrderStatus.CANCELLED, app.store().orders().findAll().get(0).status(), "超时订单应被取消");
        Assertions.equals(OrderCancelReason.EXPIRED,
                app.store().orders().findAll().get(0).cancelReason().orElseThrow(), "原因应为预约超时");
        Assertions.equals(ListingStatus.AVAILABLE, app.store().listings().findById("L013").orElseThrow().status(),
                "卖家正常时商品应回到可售");
    }

    /** PLAN 8 要求的「另一条完整命令行流程」：从登录一路走到评价，最终状态可断言。 */
    public static void t01CommandLineFlowFromLoginToReview() {
        CampusLoopApp app = CampusLoopApp.createDemo(TestFixture.CLOCK);
        DemoData.seed(app);

        String script = String.join("\n", List.of(
                "4", "U900",
                "1", "1", "1",
                "0",
                "4", "U004",
                "1",
                "生活用品", "", "书桌", "1", "n", "", "1",
                "1",
                "y",
                "0", "0",
                "4", "U001",
                "2", "1",
                "1", "1", "y",
                "0", "0",
                "4", "U004",
                "2", "1",
                "1", "y",
                "1", "5", "很满意",
                "0", "0",
                "0")) + "\n";

        ScriptedConsole console = new ScriptedConsole(app, script, true);
        console.run();
        String output = console.output();

        Assertions.isFalse(output.contains("[失败]"), "完整流程中不应出现失败提示：" + output);
        Assertions.isTrue(output.contains("已审核通过"), "应先完成审核");
        Assertions.isTrue(output.contains("已创建，状态：等待卖家接单"), "应创建订单");
        Assertions.isTrue(output.contains("已接单"), "卖家应能接单");
        Assertions.isTrue(output.contains("已标记交付"), "卖家应能标记交付");
        Assertions.isTrue(output.contains("已确认完成"), "买家应能确认完成");
        Assertions.isTrue(output.contains("评价已提交"), "买家应能提交评价");

        Assertions.equals(1, app.store().orders().count(), "应只有一条订单");
        Assertions.equals(OrderStatus.COMPLETED, app.store().orders().findAll().get(0).status(), "订单应已完成");
        Assertions.equals(ListingStatus.SOLD, app.store().listings().findById("L013").orElseThrow().status(),
                "下单的商品应已售");
        Assertions.equals(1, app.store().reviews().count(), "应有一条评价");
    }
}

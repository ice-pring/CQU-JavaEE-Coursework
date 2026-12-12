package campusloop.test;

import campusloop.Main;
import campusloop.domain.ConditionGrade;
import campusloop.domain.OrderStatus;
import campusloop.service.dto.OrderView;
import campusloop.ui.ConsoleApp;
import campusloop.ui.ConsoleIO;
import campusloop.ui.OrderProgress;
import campusloop.ui.TerminalStyle;
import campusloop.ui.TerminalText;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** 终端能力退化、文本完整性与操作指引的边界回归；不对配色审美写快照断言。 */
public final class TerminalPresentationTest {

    private TerminalPresentationTest() {
    }

    public static void automaticColorsRespectTerminalAndUserPreference() {
        Map<String, String> supported = Map.of("CAMPUSLOOP_ANSI", "1");
        Assertions.isTrue(TerminalStyle.detect(true, supported, true).colorsEnabled(), "已确认支持的交互终端可着色");
        Assertions.isFalse(TerminalStyle.detect(false, supported, true).colorsEnabled(), "重定向默认不能有颜色码");
        Assertions.isFalse(TerminalStyle.detect(true, Map.of("CAMPUSLOOP_ANSI", "1", "NO_COLOR", "1"), true)
                .colorsEnabled(), "遵守非空NO_COLOR");
        Assertions.isTrue(TerminalStyle.detect(true, Map.of("CAMPUSLOOP_ANSI", "1", "NO_COLOR", ""), true)
                .colorsEnabled(), "空NO_COLOR不关闭颜色");
        Assertions.isFalse(TerminalStyle.detect(true, Map.of("CAMPUSLOOP_ANSI", "1", "TERM", "dumb"), true)
                .colorsEnabled(), "dumb终端降级");
        Assertions.isFalse(TerminalStyle.detect(true, Map.of("CAMPUSLOOP_ANSI", "0", "WT_SESSION", "test"), true)
                .colorsEnabled(), "实际探测失败优先于终端名称");
        Assertions.isFalse(TerminalStyle.detect(true, Map.of(), true).colorsEnabled(), "未知Windows主机保守降级");
        TerminalStyle forced = TerminalStyle.detect(true, Map.of("CAMPUSLOOP_ANSI", "1", "NO_COLOR", "1"), true);
        forced.setMode("always");
        Assertions.isTrue(forced.colorsEnabled(), "用户显式参数可覆盖NO_COLOR等自动偏好");
        forced.setMode("never");
        Assertions.isFalse(forced.colorsEnabled(), "用户可明确关闭颜色");
        TerminalStyle unavailable = TerminalStyle.detect(true,
                Map.of("CAMPUSLOOP_ANSI", "0", "WT_SESSION", "test"), true);
        unavailable.setMode("always");
        Assertions.isFalse(unavailable.colorsEnabled(), "always不能绕过已确认的Windows能力失败");
        Assertions.equals("中文提示", unavailable.paint(TerminalStyle.Tone.ACCENT, "中文提示"),
                "探测失败时不能把ANSI控制码作为文字输出");
        TerminalStyle unverified = TerminalStyle.detect(true, Map.of("WT_SESSION", "test"), true);
        Assertions.isFalse(unverified.colorsEnabled(), "终端名称不能代替Windows能力实测");
        unverified.setMode("always");
        Assertions.isFalse(unverified.colorsEnabled(), "直接启动Java时未确认Windows能力也不能强制输出控制码");
        TerminalStyle redirected = TerminalStyle.detect(false, supported, true);
        redirected.setMode("always");
        Assertions.isFalse(redirected.colorsEnabled(), "Windows输出被捕获时，继承的能力标记也不能让always泄漏控制码");
    }

    public static void colorArgumentsValidateBeforeStartingBusiness() {
        for (String[] arguments : new String[][] {{"--color"}, {"--color", "rainbow"}, {"--color="}}) {
            Captured result = main(arguments, "");
            Assertions.equals(2, result.exitCode(), "错误配色参数应返回2");
            Assertions.isFalse(result.text().contains("管理员口令："), "参数错误不能开始初始化");
        }
        for (String[] arguments : new String[][] {{"--no-color", "--help"}, {"--color=never", "--help"},
                {"--color", "auto", "--help"}, {"--color=always", "--help"}}) {
            Assertions.equals(0, main(arguments, "").exitCode(), "有效颜色参数和帮助正常退出");
        }
    }

    public static void coloredAndPlainOutputPreserveTheSameContent() {
        String script = "3\n\n300\n书桌\n1\nn\n东区宿舍门口\n1\n0\n0\n";
        Captured plain = main(new String[] {"--demo"}, script);
        Captured colored = main(new String[] {"--demo", "--color=always"}, script);
        Assertions.equals(0, plain.exitCode(), "纯文本流程正常");
        Assertions.equals(0, colored.exitCode(), "着色流程正常");
        Assertions.isFalse(plain.text().contains("\u001b"), "注入流和重定向默认纯文本");
        Assertions.isTrue(colored.text().contains("\u001b["), "显式请求的着色确实生效");
        Assertions.equals(plain.text(), withoutColor(colored.text()), "颜色不能改变业务内容或输入流程");

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ConsoleIO io = console("0\n", bytes);
        io.setColorMode("always");
        io.readRaw("请选择：");
        Assertions.isTrue(bytes.toString(StandardCharsets.UTF_8).endsWith("\u001b[0m"), "键盘输入前必须重置颜色");
    }

    public static void startupFitsNarrowWindowsAndCapturedStreamsNeverAnimate() {
        for (int width : new int[] {32, 55, 56, 59, 60, 78}) {
            String previous = null;
            for (boolean motionDisabled : new boolean[] {false, true}) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                ConsoleIO io = new ConsoleIO(new BufferedReader(new StringReader("0\n")),
                        new PrintStream(bytes, true, StandardCharsets.UTF_8),
                        TerminalStyle.detect(true, Map.of("CAMPUSLOOP_ANSI", "1"), true), width);
                String[] arguments = motionDisabled ? new String[] {"--demo", "--no-animation"}
                        : new String[] {"--demo"};
                Assertions.equals(0, Main.run(arguments, io), "启动画面不能影响退出菜单");
                String colored = bytes.toString(StandardCharsets.UTF_8);
                Assertions.isFalse(colored.contains("\u001bP"), "捕获流不能泄漏Sixel图片指令");
                Assertions.isFalse(colored.matches("(?s).*\u001b\\[[0-9;?]*[ABCDEFGHJKSTfhl].*"),
                        "即使启用颜色，捕获流也不能包含光标移动、清屏或隐藏光标指令");
                String text = withoutColor(colored);
                String banner = text.substring(0, text.indexOf("  未登录"));
                for (String line : banner.split("\\R")) {
                    Assertions.isTrue(TerminalText.width(line) <= width,
                            "启动形象、标签和说明均须适应" + width + "列窗口：" + line);
                }
                Assertions.isTrue(banner.contains("CampusLoop") && banner.contains("校园二手交易")
                        && banner.contains("让闲置，重新出发。"), "保留项目名称、业务说明与欢迎语");
                if (previous != null) {
                    Assertions.equals(previous, banner, "捕获流有无关闭动画参数均直接输出相同静态画面");
                }
                previous = banner;
            }
        }
    }

    public static void chineseFieldsWrapWithoutTruncationOrControlExecution() {
        String text = "屏幕右上角有轻微划痕，正常使用不影响显示。".repeat(8) + "\ud83d\udce6e\u0301";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ConsoleIO io = console("", bytes);
        io.field("缺陷声明", text);
        String[] lines = bytes.toString(StandardCharsets.UTF_8).split("\\R");
        String prefix = "   缺陷声明：";
        String continuation = " ".repeat(TerminalText.width(prefix));
        StringBuilder restored = new StringBuilder();
        for (int index = 0; index < lines.length; index++) {
            Assertions.isTrue(TerminalText.width(lines[index]) <= 78, "长中文字段不能超过默认展示宽度");
            restored.append(lines[index].substring(index == 0 ? prefix.length() : continuation.length()));
        }
        Assertions.equals(text, restored.toString(), "折行不截断内容或拆坏代理对");
        Assertions.equals("商品[2J标题", TerminalText.clean("商品\u001b[2J标题"), "用户输入不能触发清屏控制指令");
    }

    public static void orderGuidanceMatchesViewerAndCancellationBranch() {
        Assertions.isTrue(OrderProgress.nextStep(order(OrderStatus.REQUESTED), "S1").contains("核对商品"), "卖家获得接单指引");
        Assertions.isTrue(OrderProgress.nextStep(order(OrderStatus.REQUESTED), "B1").contains("等待卖家"), "买家等待接单");
        Assertions.isTrue(OrderProgress.nextStep(order(OrderStatus.WAITING_HANDOVER), "S1").contains("再标记已交付"), "卖家先交接后标记");
        Assertions.isTrue(OrderProgress.nextStep(order(OrderStatus.WAITING_CONFIRMATION), "B1").contains("验收后确认"), "买家负责确认");
        Assertions.isTrue(OrderProgress.nextStep(order(OrderStatus.WAITING_CONFIRMATION), "S1").contains("等待买家"), "不能提示卖家确认");
        Assertions.isTrue(OrderProgress.nextStep(order(OrderStatus.WAITING_CONFIRMATION), "A1").contains("等待买家"), "管理员仅得到观察说明");
        Assertions.equals(3, OrderProgress.reachedStage(OrderStatus.COMPLETED), "完成表示已走到确认");
        Assertions.equals(-1, OrderProgress.reachedStage(OrderStatus.CANCELLED), "取消不虚构历史阶段");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        console("", bytes).orderProgress(OrderProgress.reachedStage(OrderStatus.CANCELLED));
        String output = bytes.toString(StandardCharsets.UTF_8);
        Assertions.isTrue(output.contains("已取消") && output.contains("流程终止"), "取消有明确分支");
        Assertions.isFalse(output.contains("[确认]"), "取消不能被画成完成进度");
    }

    public static void orderHintsAndMatchDetailsAreReadOnly() {
        TestFixture fixture = new TestFixture();
        String listing = fixture.approvedListing("书桌", "15.00");
        String order = fixture.app().orderService().createOrder(fixture.buyer(), listing, true).id();
        int events = fixture.app().store().eventCount();
        String buyer = runConsole(fixture, "4\n" + fixture.buyerId() + "\n2\n1\n0\n0\n0\n");
        String seller = runConsole(fixture, "4\n" + fixture.sellerId() + "\n2\n1\n0\n0\n0\n");
        Assertions.isTrue(buyer.contains("交易进度：") && buyer.contains("等待卖家接单"), "详情接入买家实际指引");
        Assertions.isTrue(seller.contains("核对商品与交接安排后接单"), "详情接入当前卖家指引");
        Assertions.equals(events, fixture.app().store().eventCount(), "查看进度不产生事件或写入");
        Assertions.equals(OrderStatus.REQUESTED, fixture.app().orderService().detail(fixture.buyer(), order).status(), "展示不能推进订单状态");

        String defect = fixture.app().listingService().publish(fixture.seller(), "显示器", "数码", "88.80",
                ConditionGrade.GOOD, true, "屏幕右上角有亮点", "东门").id();
        fixture.app().listingService().approve(fixture.admin(), defect);
        int beforeBrowse = fixture.app().store().eventCount();
        String output = runConsole(fixture, "3\n数码\n100\n\n1\nn\n东门\n1\n0\n0\n");
        Assertions.isTrue(output.contains("显示器") && output.contains("88.80") && output.contains("价格/元"),
                "匹配表格同时展示标题、价格和金额单位");
        Assertions.isTrue(output.contains("总分41.7 = 价格6.7 + 成色20.0 + 地点15.0"), "保留可验证的分项算式");
        Assertions.isTrue(output.contains("屏幕右上角有亮点"), "缺陷声明不能因美化而被隐藏");
        Assertions.equals(beforeBrowse, fixture.app().store().eventCount(), "浏览不写入");
    }

    public static void listingDetailsShowOnlyVisibleSellerRating() {
        TestFixture fixture = new TestFixture();
        String sold = fixture.approvedListing("已成交商品", "15.00");
        String order = fixture.app().orderService().createOrder(fixture.buyer(), sold, true).id();
        fixture.app().orderService().accept(fixture.seller(), order);
        fixture.app().orderService().markHandover(fixture.seller(), order);
        fixture.app().orderService().confirm(fixture.buyer(), order);
        String review = fixture.app().reviewService().submit(fixture.buyer(), order, 5, "本单评价内容").id();
        fixture.approvedListing("评分入口测试", "25.00");
        String script = "3\n\n\n评分入口测试\n1\nn\n\n1\n1\n0\n0\n";
        int before = fixture.app().store().eventCount();
        String visible = runConsole(fixture, script);
        Assertions.isTrue(visible.contains("卖家评分：5.0 分（1 条可见评价）"), "商品详情应提供卖家的有效评分");
        Assertions.isFalse(visible.contains("本单评价内容"), "公开商品详情仅展示评分汇总");
        Assertions.equals(before, fixture.app().store().eventCount(), "查看评分不写事件");
        fixture.app().reviewService().hide(fixture.admin(), review, "测试隐藏效果");
        int hiddenEvents = fixture.app().store().eventCount();
        String hidden = runConsole(fixture, script);
        Assertions.isTrue(hidden.contains("卖家评分：暂无评价（0 条可见评价）"), "隐藏评价不计入公开评分");
        Assertions.equals(hiddenEvents, fixture.app().store().eventCount(), "查看隐藏后的汇总不写事件");
    }

    public static void orderReviewsCanBeReadBackWithoutRedisplayingHiddenContent() {
        TestFixture fixture = new TestFixture();
        String listing = fixture.approvedListing("评价回看测试", "15.00");
        String order = fixture.app().orderService().createOrder(fixture.buyer(), listing, true).id();
        fixture.app().orderService().accept(fixture.seller(), order);
        fixture.app().orderService().markHandover(fixture.seller(), order);
        fixture.app().orderService().confirm(fixture.buyer(), order);
        String content = "交接过程很顺利";
        String review = fixture.app().reviewService().submit(fixture.buyer(), order, 5, content).id();
        String script = "4\n" + fixture.buyerId() + "\n2\n1\n0\n0\n0\n";
        int before = fixture.app().store().eventCount();
        String visible = runConsole(fixture, script);
        Assertions.isTrue(visible.contains("本单评价：") && visible.contains(content), "订单详情应回显本单已提交评价");
        Assertions.equals(before, fixture.app().store().eventCount(), "回看不写事件");
        fixture.app().reviewService().hide(fixture.admin(), review, "测试隐藏效果");
        int hiddenEvents = fixture.app().store().eventCount();
        String hidden = runConsole(fixture, script);
        Assertions.isTrue(hidden.contains("已隐藏（不计入公开评分"), "当事人能理解评价当前状态");
        Assertions.isFalse(hidden.contains(content), "已隐藏原文不重新出现在订单展示中");
        Assertions.equals(content, fixture.app().reviewService().allReviews(fixture.admin()).get(0).content(), "管理员管理数据保留原文");
        Assertions.equals(hiddenEvents, fixture.app().store().eventCount(), "查看隐藏状态不写事件");
    }

    private static OrderView order(OrderStatus status) {
        return new OrderView("O001", "B1", "买家", "S1", "卖家", "L001", status, 1,
                "书桌", "15.00", "良好", "卖家声明无已知缺陷", "东门", "2026-10-17 10:00:00",
                "2026-10-17 10:10:00", "—", "");
    }

    private static String runConsole(TestFixture fixture, String script) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        new ConsoleApp(fixture.app(), console(script, bytes), true).run();
        return bytes.toString(StandardCharsets.UTF_8);
    }

    private static Captured main(String[] args, String script) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int code = Main.run(args, console(script, bytes));
        return new Captured(code, bytes.toString(StandardCharsets.UTF_8));
    }

    private static ConsoleIO console(String script, ByteArrayOutputStream bytes) {
        return new ConsoleIO(new BufferedReader(new StringReader(script)), new PrintStream(bytes, true, StandardCharsets.UTF_8));
    }

    private static String withoutColor(String text) {
        return text.replaceAll("\u001b\\[[0-9;]*m", "");
    }

    private record Captured(int exitCode, String text) { }
}

package campusloop.test;

import campusloop.ui.ConsoleApp;
import campusloop.ui.ConsoleIO;
import campusloop.ui.ConsoleTable;
import campusloop.ui.TerminalStyle;
import campusloop.ui.TerminalText;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** 中文表格的宽度、内容完整性和窄窗口退化，以及新入口的只读约束。 */
public final class TableLayoutTest {
    private TableLayoutTest() { }

    public static void guidedTourUsesThreeRealTradesAndReturnsToMenus() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int exit = campusloop.Main.run(new String[] {"--demo", "--tour", "--no-animation"},
                io("\n\n\n\n\n0\n0\n", bytes, 78));
        String text = bytes.toString(StandardCharsets.UTF_8);
        Assertions.equals(0, exit, "导览后能正常退出");
        Assertions.isTrue(text.contains("01 / 商品匹配") && text.contains("04 / 平台概览"), "四屏均真实运行");
        Assertions.isTrue(text.contains("订单 3 笔") && text.contains("已成交 1 笔"), "统计来自真实场景交易");
        Assertions.isTrue(text.contains("成交金额 200.00 元"), "成交金额由已完成订单快照求和");
        Assertions.isTrue(text.contains("检查项 12 个：通过 12，失败 0"), "场景满足全部一致性规则");
        Assertions.isTrue(text.contains("已登录演示账号 李思彤"), "导览后可继续自由操作");
        Assertions.isFalse(text.contains("[失败]"), "导览没有隐藏的业务失败");
    }

    public static void guidedTourRejectsInvalidStartupCombination() {
        for (String[] args : new String[][] {{"--tour"}, {"--demo", "--tour", "--timeout", "0"}}) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            Assertions.equals(2, campusloop.Main.run(args, io("", bytes, 78)), "无效导览参数在初始化前被拒绝");
            Assertions.isFalse(bytes.toString(StandardCharsets.UTF_8).contains("管理员口令："), "不开始普通模式初始化");
        }
    }

    public static void tableWrapsChineseAndRetainsLongFields() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ConsoleIO io = io("", bytes, 78);
        ConsoleTable table = new ConsoleTable(io, new ConsoleTable.Column("编号", 6, false),
                new ConsoleTable.Column("商品", 20, false), new ConsoleTable.Column("金额/元", 10, true));
        String longText = "中文名称".repeat(15) + "Z";
        table.header(); table.row("L001", longText, "9999.99"); table.footer();
        String text = bytes.toString(StandardCharsets.UTF_8);
        for (String line : text.split("\\R")) {
            Assertions.isTrue(TerminalText.width(line) <= 78, "混合中文与数字不超出终端列宽");
        }
        Assertions.equals(15L, text.codePoints().filter(c -> c == '中').count(), "完整保留长标题，没有省略");
        Assertions.isTrue(text.contains("9999.99") && text.contains("Z"), "价格及标题末尾均保留");
    }

    public static void narrowTerminalFallsBackToReadableFields() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ConsoleIO io = io("", bytes, 32);
        ConsoleTable table = new ConsoleTable(io, new ConsoleTable.Column("编号", 10, false),
                new ConsoleTable.Column("商品", 30, false), new ConsoleTable.Column("价格", 12, true));
        table.header(); table.row("L001", "很长的中文商品名称，完整保留尾部", "25.50"); table.footer();
        String text = bytes.toString(StandardCharsets.UTF_8);
        Assertions.isTrue(text.contains("编号：L001") && text.contains("价格：25.50"), "窄窗口使用字段展示");
        for (String line : text.split("\\R")) {
            Assertions.isTrue(TerminalText.width(line) <= 32, "窄窗口仍保持行宽上限");
        }
    }

    public static void quickBrowseUsesActualServicesAndIsReadOnly() {
        TestFixture f = new TestFixture();
        f.approvedListing("快速入口商品", "29.90");
        int before = f.app().store().eventCount();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        new ConsoleApp(f.app(), io("5\n0\n0\n", bytes, 78), true).run();
        String text = bytes.toString(StandardCharsets.UTF_8);
        Assertions.isTrue(text.contains("快速入口商品") && text.contains("29.90"), "快速浏览读取真实商品");
        Assertions.isTrue(text.contains("匹配分") && text.contains("成色优先"), "显示所用策略和分数");
        Assertions.isFalse(text.contains("[失败]"), "快速入口没有隐藏异常");
        Assertions.equals(before, f.app().store().eventCount(), "浏览不改变业务记录");
    }

    public static void dashboardAndMessageMenusAreReadOnlyUntilExplicitRead() {
        TestFixture f = new TestFixture();
        String listing = f.approvedListing("界面消息", "23.00");
        f.app().orderService().createOrder(f.buyer(), listing, true);
        int events = f.app().store().eventCount();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        String script = "4\n" + f.sellerId() + "\n6\n0\n0\n4\n" + f.adminId() + "\n9\n0\n0\n";
        new ConsoleApp(f.app(), io(script, bytes, 78), true).run();
        String text = bytes.toString(StandardCharsets.UTF_8);
        Assertions.isTrue(text.contains("站内消息") && text.contains("[未读]"), "新消息在真实菜单可见");
        Assertions.isTrue(text.contains("平台概览") && text.contains("商品状态分布"), "管理员概览调用真实统计");
        Assertions.equals(1L, f.app().messageService().unreadCount(f.seller()), "打开列表不能自动读完");
        Assertions.equals(events, f.app().store().eventCount(), "看消息和概览不改业务");
    }

    private static ConsoleIO io(String input, ByteArrayOutputStream bytes, int width) {
        return new ConsoleIO(new BufferedReader(new StringReader(input)),
                new PrintStream(bytes, true, StandardCharsets.UTF_8),
                TerminalStyle.detect(false, Map.of(), false), width);
    }
}

package campusloop.test;

import campusloop.domain.OrderStatus;
import campusloop.ui.ConsoleApp;
import campusloop.ui.ConsoleIO;
import campusloop.ui.PagedSelector;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 按用户任务驱动交互，覆盖回车、返回、重试、分页、ID选择和不可逆动作确认。 */
public final class InteractionWorkflowTest {
    private InteractionWorkflowTest() { }

    public static void paginationSelectsImmediatelyAndSupportsGoingBack() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        List<Integer> pages = new ArrayList<>();
        var selected = new PagedSelector(io("1\n", bytes), 8).select(12, 12, Map.of(),
                (start, end) -> pages.add(start), () -> { }, "选择");
        Assertions.equals(1, selected.orElseThrow(), "不必翻完全部记录即可选择");
        Assertions.equals(List.of(0), pages, "直接选择时没有强制翻页");
        pages.clear();
        selected = new PagedSelector(io("p\n\np\nl010\n", bytes), 8).select(12, 12, Map.of("L010", 10),
                (start, end) -> pages.add(start), () -> { }, "选择");
        Assertions.equals(10, selected.orElseThrow(), "ID不区分大小写");
        Assertions.equals(List.of(0, 8, 0), pages, "能前进和返回上一页");
    }

    public static void allDefaultMatchingInputsAndIdSelectionWork() {
        TestFixture f = new TestFixture();
        String id = f.approvedListing("默认条件商品", "18.00");
        int events = f.app().store().eventCount();
        String output = run(f, "3\n" + "\n".repeat(7) + id.toLowerCase(java.util.Locale.ROOT) + "\n0\n0\n");
        Assertions.isTrue(output.contains("商品详情：" + id), "连续回车使用默认值，仍可按ID查看详情");
        Assertions.isFalse(output.contains("[失败]"), "默认值不能被误当成取消或非法输入");
        Assertions.equals(events, f.app().store().eventCount(), "只读匹配不产生事件");
    }

    public static void invalidPriceRetriesOnlyTheCurrentField() {
        TestFixture f = new TestFixture();
        String output = run(f, lines("4", f.sellerId(), "3", "1", "保留我的标题", "教材", "abc", "22.50",
                "2", "n", "东门", "0", "0"));
        Assertions.isTrue(output.contains("请在本项重新输入"), "错误有明确的恢复路径");
        Assertions.equals(1, f.app().store().listings().count(), "只提交一次合法表单");
        var listing = f.app().store().listings().findAll().get(0);
        Assertions.equals("保留我的标题", listing.title(), "输错价格不会丢掉前面的输入");
        Assertions.equals("22.50", campusloop.domain.MoneyRules.format(listing.price()), "使用修正后的金额");
    }

    public static void emptyResultsCanEditCriteriaWithoutLeavingBrowse() {
        TestFixture f = new TestFixture();
        String id = f.approvedListing("重新筛选商品", "18.00");
        String script = lines("3", "不存在类别", "", "", "1", "n", "", "1", "3")
                + "\n".repeat(6) + lines(id, "0", "0");
        String output = run(f, script);
        Assertions.isTrue(output.contains("没有符合条件的商品"), "确实先进入空结果状态");
        Assertions.isTrue(output.contains("商品详情：" + id), "在当前页面放宽条件后即可选择商品");
        Assertions.isFalse(output.contains("[失败]"), "修改条件不产生无效流程");
    }

    public static void unchangedEditDoesNotCreateANewVersion() {
        TestFixture f = new TestFixture();
        String id = f.approvedListing("保持原值", "19.00");
        f.app().listingService().withdraw(f.seller(), id);
        int events = f.app().store().eventCount();
        String output = run(f, lines("4", f.sellerId(), "3", "2", id, "1") + "\n".repeat(6) + lines("0", "0"));
        Assertions.isTrue(output.contains("内容没有变化"), "全部回车沿用原值，不意外取消表单");
        Assertions.equals(1, f.app().listingService().detail(id).version(), "没有内容变化就不递增版本");
        Assertions.equals(events, f.app().store().eventCount(), "不生成虚假的修改事件");
    }

    public static void backCancelsTheWholeUnsavedForm() {
        TestFixture f = new TestFixture();
        String id = f.approvedListing("编辑前标题", "19.00");
        f.app().listingService().withdraw(f.seller(), id);
        int events = f.app().store().eventCount();
        String output = run(f, lines("4", f.sellerId(), "3", "2", id, "1", "不应保存的新标题", "/back", "0", "0"));
        Assertions.isTrue(output.contains("已取消当前表单"), "返回给出明确反馈");
        Assertions.isFalse(output.contains("[失败]"), "主动返回不是操作失败");
        Assertions.equals("编辑前标题", f.app().listingService().detail(id).title(), "没有部分保存");
        Assertions.equals(events, f.app().store().eventCount(), "返回不写历史");
    }

    public static void irreversibleOrderActionsDefaultToNo() {
        for (boolean buyerConfirmation : new boolean[] {false, true}) {
            TestFixture f = new TestFixture();
            String listing = f.approvedListing("确认安全边界", "33.00");
            String order = f.app().orderService().createOrder(f.buyer(), listing, true).id();
            f.app().orderService().accept(f.seller(), order);
            if (buyerConfirmation) { f.app().orderService().markHandover(f.seller(), order); }
            OrderStatus before = f.app().orderService().detail(f.buyer(), order).status();
            int events = f.app().store().eventCount();
            String actor = buyerConfirmation ? f.buyerId() : f.sellerId();
            String output = run(f, lines("4", actor, "2", order, "1", "", "0", "0", "0"));
            Assertions.isTrue(output.contains("状态保持不变"), "回车不给不可逆操作作肯定确认");
            Assertions.equals(before, f.app().orderService().detail(f.buyer(), order).status(), "未改变订单阶段");
            Assertions.equals(events, f.app().store().eventCount(), "未生成成功历史或提醒");
        }
    }

    public static void messageCanOpenItsAuthorizedOrder() {
        TestFixture f = new TestFixture();
        String listing = f.approvedListing("消息直达商品", "24.00");
        String order = f.app().orderService().createOrder(f.buyer(), listing, true).id();
        int events = f.app().store().eventCount();
        String output = run(f, lines("4", f.sellerId(), "6", "1", "1", "0", "0", "0", "0"));
        Assertions.isTrue(output.contains("订单详情：" + order), "从消息直达同一笔订单");
        Assertions.equals(0L, f.app().messageService().unreadCount(f.seller()), "明确打开的消息变为已读");
        Assertions.equals(events, f.app().store().eventCount(), "导航不改业务状态");
    }

    public static void cancellingPolicySelectionReturnsToTheSameResults() {
        TestFixture f = new TestFixture();
        String id = f.approvedListing("保留浏览上下文", "21.00");
        String output = run(f, lines("5", "2", "0", id, "0", "0"));
        Assertions.isTrue(output.contains("商品详情：" + id), "策略菜单0返回原结果，而非意外退出浏览");
        Assertions.isFalse(output.contains("[失败]"), "返回后编号上下文仍然正确");
    }

    public static void availableListingDoesNotCollectAnImpossibleEditForm() {
        TestFixture f = new TestFixture();
        String id = f.approvedListing("可交易商品", "21.00");
        int events = f.app().store().eventCount();
        String output = run(f, lines("4", f.sellerId(), "3", "2", id, "1", "0", "0"));
        Assertions.isTrue(output.contains("请先下架") || output.contains("请先下架/撤回"), "提前给出可操作的状态指引");
        Assertions.isFalse(output.contains("标题（原："), "不收集最终注定失败的编辑内容");
        Assertions.equals(events, f.app().store().eventCount(), "没有更改商品");
    }

    private static ConsoleIO io(String script, ByteArrayOutputStream bytes) {
        return new ConsoleIO(new BufferedReader(new StringReader(script)), new PrintStream(bytes, true, StandardCharsets.UTF_8));
    }
    private static String run(TestFixture f, String script) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        new ConsoleApp(f.app(), io(script, bytes), true).run();
        return bytes.toString(StandardCharsets.UTF_8);
    }
    private static String lines(String... values) { return String.join("\n", values) + "\n"; }
}

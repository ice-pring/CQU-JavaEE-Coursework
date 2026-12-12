package campusloop.test;

import campusloop.domain.ConditionGrade;
import campusloop.domain.Order;
import campusloop.domain.OrderAction;
import campusloop.domain.OrderStates;
import campusloop.domain.OrderStatus;
import campusloop.policy.RankingPolicy;
import campusloop.policy.RankingPolicyFactory;
import campusloop.service.ServiceException;
import campusloop.service.dto.CheckItem;
import campusloop.service.dto.MatchQuery;
import campusloop.service.check.CheckGroup;
import campusloop.service.check.CheckRule;
import campusloop.ui.ConsoleIO;
import campusloop.ui.MenuInvoker;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 从业务契约验证重构：迁移矩阵、失败原子性、构建隔离和实际调用，不比较源码形式。 */
public final class ArchitectureUpgradeTest {
    private ArchitectureUpgradeTest() { }

    public static void factoryKeepsStablePolicies() {
        Assertions.equals(3, RankingPolicyFactory.available().size(), "仍有三种独立策略");
        Assertions.equals("预算优先", RankingPolicyFactory.create(" budget_first ").label(), "大小写和空格可归一化");
        Assertions.equals(RankingPolicy.all(), RankingPolicyFactory.available(), "菜单与工厂共用目录");
        Assertions.throwsException(IllegalArgumentException.class,
                () -> RankingPolicyFactory.create("unknown"), "未知策略不能默默降级");
        Assertions.throwsException(UnsupportedOperationException.class,
                () -> RankingPolicyFactory.available().clear(), "策略目录不能被调用方改写");
    }

    public static void builderProducesIndependentQueries() {
        MatchQuery.Builder builder = MatchQuery.builder().budget("20.00").category("教材")
                .minimumCondition(ConditionGrade.GOOD).excludeKnownDefects(true);
        MatchQuery first = builder.build();
        MatchQuery second = builder.budget("50.00").preferredPickupPoint("东门").build();
        Assertions.equals("20.00", first.budgetText(), "修改构建器不能污染旧查询");
        Assertions.equals("50.00", second.budgetText(), "新查询使用新值");
        Assertions.equals(new MatchQuery(null, null, null, null, false, null), MatchQuery.none(), "缺省语义不变");
        TestFixture f = new TestFixture();
        MatchQuery invalid = MatchQuery.builder().budget("-1").build();
        Assertions.throwsException(ServiceException.class,
                () -> f.app().matchService().match(f.buyer(), invalid, RankingPolicy.all().get(0)),
                "建造者不能绕过服务层的金额校验");
    }

    public static void prototypePreservesSubtypeAndIsolation() {
        TestFixture f = new TestFixture();
        var original = f.app().store().users().findById(f.sellerId()).orElseThrow();
        var copy = original.deepCopy();
        Assertions.equals(original.getClass(), copy.getClass(), "原型保留具体账号类型");
        copy.freeze();
        Assertions.isFalse(original.isFrozen(), "副本变更不影响原对象");
        Assertions.isFalse(f.app().store().users().findById(f.sellerId()).orElseThrow().isFrozen(), "不污染主状态");
    }

    public static void stateObjectsFollowIndependentBusinessMatrix() {
        Map<OrderStatus, Map<OrderAction, OrderStatus>> expected = Map.of(
                OrderStatus.REQUESTED, Map.of(OrderAction.ACCEPT, OrderStatus.WAITING_HANDOVER,
                        OrderAction.CANCEL, OrderStatus.CANCELLED, OrderAction.EXPIRE, OrderStatus.CANCELLED),
                OrderStatus.WAITING_HANDOVER, Map.of(OrderAction.HANDOVER, OrderStatus.WAITING_CONFIRMATION,
                        OrderAction.CANCEL, OrderStatus.CANCELLED),
                OrderStatus.WAITING_CONFIRMATION, Map.of(OrderAction.CONFIRM, OrderStatus.COMPLETED),
                OrderStatus.COMPLETED, Map.of(), OrderStatus.CANCELLED, Map.of());
        for (OrderStatus status : OrderStatus.values()) {
            for (OrderAction action : OrderAction.values()) {
                Assertions.equals(java.util.Optional.ofNullable(expected.get(status).get(action)),
                        OrderStates.forStatus(status).next(action), "逐一校验五种状态与五种动作：" + status + "/" + action);
            }
            Assertions.equals(java.util.Set.copyOf(expected.get(status).values()), status.allowedTargets(),
                    "公开迁移查询与状态对象一致");
        }
    }

    public static void invalidDomainArgumentsDoNotPartiallyAdvanceState() {
        TestFixture f = new TestFixture();
        String listing = f.approvedListing("领域输入校验", "18.00");
        String id = f.app().orderService().createOrder(f.buyer(), listing, true).id();
        Order copy = f.app().store().orders().findById(id).orElseThrow();
        Assertions.throwsException(NullPointerException.class, () -> copy.accept(null), "无效时间被拒绝");
        Assertions.equals(OrderStatus.REQUESTED, copy.status(), "拒绝后领域对象也不能提前接单");
        Assertions.isTrue(copy.acceptedAt().isEmpty(), "不能留下半个时间字段");
    }

    public static void compositeRunsNestedRulesOnceInOrder() {
        List<String> calls = new ArrayList<>();
        CheckGroup root = new CheckGroup("root",
                new CheckRule("A", () -> { calls.add("A"); return CheckItem.pass("A", "one", ""); }),
                new CheckGroup("nested",
                        new CheckRule("B", () -> { calls.add("B"); return CheckItem.fail("B", "two", "X", "异常"); }),
                        new CheckGroup("deeper", new CheckRule("C", () -> {
                            calls.add("C"); return CheckItem.pass("C", "three", "");
                        }))));
        var results = root.evaluate();
        Assertions.equals(List.of("A", "B", "C"), calls, "嵌套组保持顺序且叶子执行一次");
        Assertions.isFalse(results.get(1).passed(), "组合不能吞掉失败项");
        Assertions.throwsException(UnsupportedOperationException.class, results::clear, "汇总结果不可外部修改");
    }

    public static void templateDoesNotCommitAnyFailedStage() {
        TestFixture f = new TestFixture();
        String listing = f.approvedListing("模板失败边界", "28.00");
        String order = f.app().orderService().createOrder(f.buyer(), listing, true).id();
        int events = f.app().store().eventCount();
        f.app().store().setCommitInterceptor(() -> { throw new IllegalStateException("模拟失败"); });
        Assertions.throwsException(IllegalStateException.class,
                () -> f.app().orderService().accept(f.seller(), order), "模板提交失败可被观察");
        Assertions.equals(OrderStatus.REQUESTED, f.app().orderService().detail(f.buyer(), order).status(), "接单回滚");
        Assertions.equals(events, f.app().store().eventCount(), "审计也没有部分追加");
        Assertions.equals(0L, f.app().messageService().unreadCount(f.buyer()), "失败接单不能生成消息");
        f.app().store().clearCommitInterceptor();
        f.app().orderService().accept(f.seller(), order);
        f.app().orderService().markHandover(f.seller(), order);
        int before = f.app().store().eventCount();
        f.app().store().setCommitInterceptor(() -> { throw new IllegalStateException("模拟确认失败"); });
        Assertions.throwsException(IllegalStateException.class,
                () -> f.app().orderService().confirm(f.buyer(), order), "联动确认同样经过模板提交");
        Assertions.equals(OrderStatus.WAITING_CONFIRMATION, f.app().orderService().detail(f.buyer(), order).status(), "订单未完成");
        Assertions.equals(campusloop.domain.ListingStatus.RESERVED,
                f.app().listingService().detail(listing).status(), "商品仍然预订");
        Assertions.equals(before, f.app().store().eventCount(), "确认失败不写历史");
    }

    public static void invokerRunsCommandAndReportsErrorsWithoutStack() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ConsoleIO io = new ConsoleIO(new BufferedReader(new StringReader("")),
                new PrintStream(bytes, true, StandardCharsets.UTF_8));
        MenuInvoker invoker = new MenuInvoker(io);
        Assertions.isFalse(invoker.invoke(() -> false), "退出命令的返回值被保留");
        Assertions.isTrue(invoker.invoke(() -> { throw new campusloop.service.ValidationException("请输入有效价格"); }),
                "业务错误后仍可继续操作");
        String text = bytes.toString(StandardCharsets.UTF_8);
        Assertions.isTrue(text.contains("请输入有效价格"), "展示可操作错误");
        Assertions.isFalse(text.contains("Exception"), "不泄漏 Java 堆栈");
    }
}

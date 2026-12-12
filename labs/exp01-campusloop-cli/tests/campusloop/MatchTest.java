package campusloop.test;

import campusloop.domain.ConditionGrade;
import campusloop.domain.Listing;
import campusloop.domain.ListingSnapshot;
import campusloop.policy.BudgetFirstPolicy;
import campusloop.policy.ConditionFirstPolicy;
import campusloop.policy.LocationFirstPolicy;
import campusloop.policy.MatchCriteria;
import campusloop.policy.MatchScore;
import campusloop.policy.MatchScorer;
import campusloop.policy.RankingPolicy;
import campusloop.policy.ScoreComponent;
import campusloop.service.ValidationException;
import campusloop.service.dto.MatchQuery;
import campusloop.service.dto.MatchResult;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * P1A 匹配测试：T19（策略切换、缺省偏好归一化、贡献求和）与 T20（预算边界、同分稳定排序）。
 *
 * <p>测试数据刻意造成「三种策略排出三种不同顺序」：
 * <pre>
 * A 100.00 良好 东门   B 195.00 近新 西门   C 180.00 可用 东门   D 60.00 可用 东门   E 20.00 可用 西门
 * 预算 200，偏好地点 东门
 * </pre>
 */
public final class MatchTest {

    private static final Instant T0 = Instant.parse("2026-10-13T04:00:00Z");
    private static final BigDecimal BUDGET_200 = new BigDecimal("200.00");
    private static final String PICKUP_EAST = "东门";

    private MatchTest() {
    }

    // ------------------------------------------------------------------
    // 测试数据
    // ------------------------------------------------------------------

    private static Listing listing(String id, String price, ConditionGrade condition, String pickupPoint) {
        Listing listing = Listing.publishNew(id, "U001", "测试商品" + id, "测试类别",
                new BigDecimal(price), condition, false, "", pickupPoint, T0);
        listing.approve();
        return listing;
    }

    private static Listing itemA() {
        return listing("L001", "100.00", ConditionGrade.GOOD, PICKUP_EAST);
    }

    private static Listing itemB() {
        return listing("L002", "195.00", ConditionGrade.LIKE_NEW, "西门");
    }

    private static Listing itemC() {
        return listing("L003", "180.00", ConditionGrade.USABLE, PICKUP_EAST);
    }

    private static Listing itemD() {
        return listing("L004", "60.00", ConditionGrade.USABLE, PICKUP_EAST);
    }

    private static Listing itemE() {
        return listing("L005", "20.00", ConditionGrade.USABLE, "西门");
    }

    private static MatchCriteria fullCriteria() {
        return MatchCriteria.of(BUDGET_200, null, null, null, false, PICKUP_EAST);
    }

    private static String format(MatchScore score) {
        return MatchScorer.format(score.total());
    }

    private static List<String> ids(List<MatchResult> results) {
        return results.stream().map(result -> result.listing().id()).toList();
    }

    /** 在服务层建立与上面五个商品一致的数据。 */
    private static void seedFiveListings(TestFixture fixture) {
        fixture.approvedListing("商品A", "测试类别", "100.00", ConditionGrade.GOOD, PICKUP_EAST);
        fixture.approvedListing("商品B", "测试类别", "195.00", ConditionGrade.LIKE_NEW, "西门");
        fixture.approvedListing("商品C", "测试类别", "180.00", ConditionGrade.USABLE, PICKUP_EAST);
        fixture.approvedListing("商品D", "测试类别", "60.00", ConditionGrade.USABLE, PICKUP_EAST);
        fixture.approvedListing("商品E", "测试类别", "20.00", ConditionGrade.USABLE, "西门");
    }

    private static MatchQuery fullQuery() {
        return new MatchQuery(null, "200.00", null, null, false, PICKUP_EAST);
    }

    // ------------------------------------------------------------------
    // T19
    // ------------------------------------------------------------------

    /** 同一份数据、同一套条件，切换策略后排序确实不同。 */
    public static void t19PolicySwitchChangesOrder() {
        TestFixture f = new TestFixture();
        seedFiveListings(f);

        List<String> budgetFirst = ids(f.app().matchService().match(f.buyer(), fullQuery(), new BudgetFirstPolicy()));
        List<String> conditionFirst = ids(f.app().matchService().match(f.buyer(), fullQuery(), new ConditionFirstPolicy()));
        List<String> locationFirst = ids(f.app().matchService().match(f.buyer(), fullQuery(), new LocationFirstPolicy()));

        Assertions.equals(List.of("L004", "L005", "L001", "L003", "L002"), budgetFirst,
                "预算优先：先看便宜的，再看成色与地点");
        Assertions.equals(List.of("L001", "L004", "L002", "L005", "L003"), conditionFirst,
                "成色优先：近新与良好排前面");
        Assertions.equals(List.of("L004", "L001", "L003", "L005", "L002"), locationFirst,
                "地点优先：东门的商品靠前，同分按价格升序");

        Assertions.notEquals(budgetFirst, conditionFirst, "预算优先与成色优先的排序必须不同");
        Assertions.notEquals(budgetFirst, locationFirst, "预算优先与地点优先的排序必须不同");
        Assertions.notEquals(conditionFirst, locationFirst, "成色优先与地点优先的排序必须不同");
    }

    /** 分项贡献求和等于总分；展示值由未舍入的值四舍五入得到。 */
    public static void t19ContributionSumEqualsTotal() {
        List<Listing> items = List.of(itemA(), itemB(), itemC(), itemD(), itemE());
        MatchCriteria criteria = fullCriteria();
        for (RankingPolicy policy : RankingPolicy.all()) {
            for (Listing item : items) {
                MatchScore score = MatchScorer.score(item, criteria, policy);
                BigDecimal sum = BigDecimal.ZERO;
                int counted = 0;
                for (ScoreComponent component : ScoreComponent.values()) {
                    BigDecimal contribution = score.contribution(component).orElse(null);
                    if (contribution != null) {
                        sum = sum.add(contribution);
                        counted++;
                    }
                }
                Assertions.equals(3, counted, policy.label() + " 下三个分项都应参与（预算与地点都已输入）");
                Assertions.isTrue(sum.subtract(score.total()).abs().compareTo(new BigDecimal("0.000001")) <= 0,
                        policy.label() + " " + item.id() + " 的分项贡献求和应等于总分：" + sum + " vs " + score.total());
                Assertions.equals(100, score.effectiveWeightSum(),
                        policy.label() + " 三个分项都参与时有效权重之和应为 100");
            }
        }
    }

    /** PLAN 6.1 的示例：预算 200、价格 100、成色良好、地点相同、预算优先 → 总分 65.0。 */
    public static void t19PlanExampleTotals() {
        MatchScore score = MatchScorer.score(itemA(), fullCriteria(), new BudgetFirstPolicy());
        Assertions.equals("65.0", format(score), "预算优先下示例商品总分应为 65.0");
        Assertions.equals("价格30.0 + 成色20.0 + 地点15.0", score.breakdownText(), "分项贡献应与 PLAN 示例一致");
        Assertions.equals("L001 总分65.0 = 价格30.0 + 成色20.0 + 地点15.0", score.describe("L001"),
                "一行结果的格式应与 PLAN 示例一致");

        // 其余四项的展示总分（未舍入值不同，展示保留 1 位小数）
        Assertions.equals("26.5", format(MatchScorer.score(itemB(), fullCriteria(), new BudgetFirstPolicy())),
                "195.00 的商品总分 26.5");
        Assertions.equals("36.0", format(MatchScorer.score(itemC(), fullCriteria(), new BudgetFirstPolicy())),
                "180.00 的商品总分 36.0");
        Assertions.equals("72.0", format(MatchScorer.score(itemD(), fullCriteria(), new BudgetFirstPolicy())),
                "60.00 的商品总分 72.0");
        Assertions.equals("69.0", format(MatchScorer.score(itemE(), fullCriteria(), new BudgetFirstPolicy())),
                "20.00 的商品总分 69.0");
    }

    /** 只输入成色偏好时，价格与地点项被去掉，总分按有效权重重新归一化。 */
    public static void t19DefaultsRenormalize() {
        TestFixture f = new TestFixture();
        seedFiveListings(f);
        MatchQuery onlyCondition = new MatchQuery(null, null, null, null, false, null);

        List<MatchResult> results = f.app().matchService().match(f.buyer(), onlyCondition, new BudgetFirstPolicy());
        Assertions.equals(List.of("L002", "L001", "L005", "L004", "L003"), ids(results),
                "只剩成色项时：近新 > 良好 > 可用，可用档同分按价格升序");
        Assertions.equals(25, results.get(0).effectiveWeightSum(), "只剩成色项时有效权重之和应为成色的权重 25");
        Assertions.equals("100.0", results.get(0).totalText(), "近新商品总分应为 100.0（唯一分项归一化后满分）");
        Assertions.equals("成色100.0", results.get(0).breakdownText(), "未参与的项不应出现在贡献里");

        MatchScore score = MatchScorer.score(itemD(), MatchCriteria.empty(), new BudgetFirstPolicy());
        Assertions.isTrue(score.contribution(ScoreComponent.PRICE).isEmpty(), "未输入预算时价格分项不参与");
        Assertions.isTrue(score.contribution(ScoreComponent.LOCATION).isEmpty(), "未输入地点偏好时地点分项不参与");
        Assertions.equals("60.0", format(score), "可用档成色归一化后总分为 60.0");
    }

    /** 硬过滤：下架、待审核、已预订、本人商品与冻结卖家的商品都不进入结果。 */
    public static void t19FiltersExcludeIneligible() {
        TestFixture f = new TestFixture();
        String visible = f.approvedListing("可售商品", "测试类别", "50.00", ConditionGrade.GOOD, PICKUP_EAST);
        String pending = f.pendingListing("待审核商品", "60.00");
        String rejected = f.pendingListing("将被拒绝的商品", "70.00");
        f.app().listingService().reject(f.admin(), rejected, "信息不完整");
        String reserved = f.approvedListing("将被预订的商品", "测试类别", "80.00",
                ConditionGrade.GOOD, PICKUP_EAST);
        f.app().orderService().createOrder(f.outsider(), reserved, true);
        // 买家自己发布的商品
        String own = f.app().listingService()
                .publish(f.buyer(), "买家自己的商品", "测试类别", "90.00", ConditionGrade.LIKE_NEW, false, "", PICKUP_EAST)
                .id();
        f.app().listingService().approve(f.admin(), own);

        List<String> asBuyer = ids(f.app().matchService().match(f.buyer(), MatchQuery.none(), new BudgetFirstPolicy()));
        Assertions.equals(List.of(visible), asBuyer,
                "买家只应看到卖家的可售商品，不含待审核/已下架/已预订/本人商品");

        List<String> asOutsider = ids(f.app().matchService()
                .match(f.outsider(), MatchQuery.none(), new BudgetFirstPolicy()));
        Assertions.isTrue(asOutsider.contains(visible), "旁观者可以看到卖家的可售商品");
        Assertions.isTrue(asOutsider.contains(own), "旁观者可以看到买家发布的商品");
        Assertions.isFalse(asOutsider.contains(pending), "待审核商品不应出现");
        Assertions.isFalse(asOutsider.contains(rejected), "已下架商品不应出现");
        Assertions.isFalse(asOutsider.contains(reserved), "已预订商品不应出现");

        List<String> asGuest = ids(f.app().matchService().match(null, MatchQuery.none(), new BudgetFirstPolicy()));
        Assertions.isFalse(asGuest.contains(reserved), "游客结果同样不含已预订商品");
        Assertions.isFalse(asGuest.contains(pending), "游客结果同样不含待审核商品");

        // 冻结卖家后，其商品再次从结果中消失
        f.app().userService().freeze(f.admin(), f.sellerId());
        List<String> afterFreeze = ids(f.app().matchService()
                .match(f.outsider(), MatchQuery.none(), new BudgetFirstPolicy()));
        Assertions.isFalse(afterFreeze.contains(visible), "冻结卖家的商品不应再出现");
    }

    // ------------------------------------------------------------------
    // T20
    // ------------------------------------------------------------------

    /** 预算边界与同分稳定排序。 */
    public static void t20BudgetBoundaryAndStableOrdering() {
        TestFixture f = new TestFixture();
        String exact = f.approvedListing("正好等于预算的商品", "测试类别", "200.00",
                ConditionGrade.LIKE_NEW, PICKUP_EAST);
        String over = f.approvedListing("超预算一分的商品", "测试类别", "200.01",
                ConditionGrade.LIKE_NEW, PICKUP_EAST);
        String tieA = f.approvedListing("同分商品A", "测试类别", "120.00", ConditionGrade.GOOD, PICKUP_EAST);
        String tieB = f.approvedListing("同分商品B", "测试类别", "120.00", ConditionGrade.GOOD, PICKUP_EAST);

        // 预算 0、负数、非数字都应被拒绝
        Assertions.throwsException(ValidationException.class,
                () -> f.app().matchService().match(f.buyer(),
                        new MatchQuery(null, "0", null, null, false, null), new BudgetFirstPolicy()),
                "预算 0 应被拒绝");
        Assertions.throwsException(ValidationException.class,
                () -> f.app().matchService().match(f.buyer(),
                        new MatchQuery(null, "-1", null, null, false, null), new BudgetFirstPolicy()),
                "负预算应被拒绝");
        Assertions.throwsException(ValidationException.class,
                () -> f.app().matchService().match(f.buyer(),
                        new MatchQuery(null, "abc", null, null, false, null), new BudgetFirstPolicy()),
                "非数字预算应被拒绝");

        // 预算恰好等于价格：商品可以入选，价格分为 0
        List<MatchResult> exactResults = f.app().matchService().match(f.buyer(),
                new MatchQuery("测试类别", "200.00", null, null, false, PICKUP_EAST), new BudgetFirstPolicy());
        List<String> exactIds = ids(exactResults);
        Assertions.isTrue(exactIds.contains(exact), "预算恰好相等的商品可以入选");
        Assertions.isFalse(exactIds.contains(over), "超过预算 0.01 元的商品应被排除");
        MatchResult exactResult = exactResults.stream()
                .filter(result -> result.listing().id().equals(exact))
                .findFirst()
                .orElseThrow(() -> new AssertionError("应能找到预算相等的商品"));
        Assertions.isTrue(exactResult.breakdownText().contains("价格0.0"), "预算恰好相等时价格贡献为 0.0");

        // 预算上限本身可以被接受
        List<MatchResult> upper = f.app().matchService().match(f.buyer(),
                new MatchQuery(null, "99999.99", null, null, false, null), new BudgetFirstPolicy());
        Assertions.equals(4, upper.size(), "上限预算应接受全部四件可售商品");

        // 同分：价格相同、成色与地点相同 → 按商品 ID 升序
        List<String> tieIds = ids(f.app().matchService().match(f.buyer(),
                new MatchQuery("测试类别", "200.00", null, null, false, PICKUP_EAST), new BudgetFirstPolicy()));
        int indexA = tieIds.indexOf(tieA);
        int indexB = tieIds.indexOf(tieB);
        Assertions.isTrue(indexA >= 0 && indexB >= 0, "两件同分商品都应出现");
        Assertions.isTrue(indexA < indexB, "总分相同时按商品 ID 升序：" + tieA + " 应排在 " + tieB + " 前面");

        // 同分但价格不同 → 价格升序优先于 ID
        MatchScore scoreCheap = MatchScorer.score(itemD(), fullCriteria(), new LocationFirstPolicy());
        MatchScore scoreExpensive = MatchScorer.score(itemA(), fullCriteria(), new LocationFirstPolicy());
        Assertions.equals(0, scoreCheap.total().compareTo(scoreExpensive.total()),
                "地点优先下 60.00 与 100.00 的商品总分相同");
        TestFixture ties = new TestFixture();
        String expensiveFirst = ties.approvedListing("先发布的贵商品", "测试类别", "100.00",
                ConditionGrade.GOOD, PICKUP_EAST);
        String cheapLater = ties.approvedListing("后发布的便宜商品", "测试类别", "60.00",
                ConditionGrade.USABLE, PICKUP_EAST);
        List<String> tieOrder = ids(ties.app().matchService().match(ties.buyer(),
                new MatchQuery(null, "200.00", null, null, false, PICKUP_EAST), new LocationFirstPolicy()));
        Assertions.isTrue(tieOrder.indexOf(cheapLater) < tieOrder.indexOf(expensiveFirst),
                "总分相同时价格低的排在前面（与商品 ID 无关）");
    }

    /** 价格分与地点分的边界行为。 */
    public static void t20PriceAndLocationScoreBoundaries() {
        Assertions.equals("0.0", MatchScorer.format(MatchScorer.priceScore(new BigDecimal("200.00"), BUDGET_200)),
                "价格等于预算时价格分为 0");
        Assertions.equals("0.5", MatchScorer.format(MatchScorer.priceScore(new BigDecimal("100.00"), BUDGET_200)),
                "价格是预算一半时价格分为 0.5");
        Assertions.throwsException(IllegalArgumentException.class,
                () -> MatchScorer.priceScore(new BigDecimal("10.00"), BigDecimal.ZERO), "预算 0 无法计算价格分");
        Assertions.equals("1", MatchScorer.locationScore(PICKUP_EAST, PICKUP_EAST).toPlainString(),
                "交接地点相同得 1 分");
        Assertions.equals("0", MatchScorer.locationScore("西门", PICKUP_EAST).toPlainString(),
                "交接地点不同得 0 分");

        // 快照不使用匹配分数，这里顺带确认匹配不会改动商品本身
        Listing listing = itemA();
        int versionBefore = listing.version();
        MatchScorer.score(listing, fullCriteria(), new BudgetFirstPolicy());
        Assertions.equals(versionBefore, listing.version(), "打分不应改变商品的内容版本");
        Assertions.isTrue(ListingSnapshot.capture(listing, "U002", T0).price().compareTo(listing.price()) == 0,
                "快照价格仍等于商品价格");
    }

    /** 缺省地点导致循环小数时，显示贡献之和也必须等于显示总分，原始分数保持不变。 */
    public static void t20DisplayedContributionsSumToDisplayedTotal() {
        Listing item = listing("L010", "161.90", ConditionGrade.LIKE_NEW, PICKUP_EAST);
        MatchCriteria noLocation = MatchCriteria.of(BUDGET_200, null, null, null, false, null);
        MatchScore example = MatchScorer.score(item, noLocation, new BudgetFirstPolicy());
        BigDecimal rawTotal = example.total();
        BigDecimal rawPrice = example.contribution(ScoreComponent.PRICE).orElseThrow();
        Assertions.equals("42.9", example.totalText(), "示例显示总分四舍五入为 42.9");
        Assertions.equals("价格13.5 + 成色29.4", example.breakdownText(),
                "0.1 分配给余数较大的价格项，等号两侧严格一致");
        Assertions.equals(rawTotal, example.total(), "展示分配不得改动原始排序分数");
        Assertions.equals(rawPrice, example.contribution(ScoreComponent.PRICE).orElseThrow(),
                "展示分配不得改动原始贡献");

        for (RankingPolicy policy : RankingPolicy.all()) {
            for (ConditionGrade condition : ConditionGrade.values()) {
                for (String price : List.of("0.01", "161.90", "199.99", "200.00")) {
                    Listing candidate = listing("L011", price, condition, "西门");
                    for (MatchCriteria criteria : List.of(noLocation, fullCriteria(), MatchCriteria.empty(),
                            MatchCriteria.of(null, null, null, null, false, PICKUP_EAST))) {
                        MatchScore score = MatchScorer.score(candidate, criteria, policy);
                        BigDecimal displayedSum = BigDecimal.ZERO;
                        for (String part : score.breakdownText().split(" \\+ ")) {
                            Assertions.isFalse(part.contains("-"), "任何展示贡献均不能因舍入调整变成负数");
                            displayedSum = displayedSum.add(new BigDecimal(part.replaceAll("[^0-9.]", "")));
                        }
                        Assertions.equals(0, displayedSum.compareTo(new BigDecimal(score.totalText())),
                                "各策略与缺省偏好下，显示贡献之和等于显示总分：" + score.describe(candidate.id()));
                    }
                }
            }
        }
    }
}

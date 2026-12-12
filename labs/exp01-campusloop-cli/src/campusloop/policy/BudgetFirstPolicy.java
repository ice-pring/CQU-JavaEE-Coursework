package campusloop.policy;

/**
 * 预算优先：更看重「离预算还有多少空间」，权重 价格 60 / 成色 25 / 地点 15。
 */
public final class BudgetFirstPolicy implements RankingPolicy {

    /** 策略标识。 */
    public static final String ID = "BUDGET_FIRST";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String label() {
        return "预算优先";
    }

    @Override
    public int weight(ScoreComponent component) {
        return switch (component) {
            case PRICE -> 60;
            case CONDITION -> 25;
            case LOCATION -> 15;
        };
    }
}

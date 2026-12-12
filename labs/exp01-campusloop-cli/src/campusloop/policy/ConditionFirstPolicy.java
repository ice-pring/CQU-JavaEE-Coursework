package campusloop.policy;

/**
 * 成色优先：更看重商品状况，权重 价格 25 / 成色 60 / 地点 15。
 */
public final class ConditionFirstPolicy implements RankingPolicy {

    /** 策略标识。 */
    public static final String ID = "CONDITION_FIRST";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String label() {
        return "成色优先";
    }

    @Override
    public int weight(ScoreComponent component) {
        return switch (component) {
            case PRICE -> 25;
            case CONDITION -> 60;
            case LOCATION -> 15;
        };
    }
}

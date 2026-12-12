package campusloop.policy;

/**
 * 地点优先：更看重取货是否方便，权重 价格 20 / 成色 20 / 地点 60。
 *
 * <p>地点分只比较「是否与用户选定的交接地点相同」，不代表实际距离。
 */
public final class LocationFirstPolicy implements RankingPolicy {

    /** 策略标识。 */
    public static final String ID = "LOCATION_FIRST";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String label() {
        return "地点优先";
    }

    @Override
    public int weight(ScoreComponent component) {
        return switch (component) {
            case PRICE -> 20;
            case CONDITION -> 20;
            case LOCATION -> 60;
        };
    }
}

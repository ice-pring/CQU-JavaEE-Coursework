package campusloop.policy;

/**
 * 匹配打分的分项。
 *
 * <p>三个分项与 PLAN 6.1 一一对应：价格分 P、成色分 C、地点分 L。
 * 分项是否参与打分由 {@link RankingPolicy#participates(ScoreComponent, MatchCriteria)} 决定：
 * 未输入预算就去掉价格项，未输入地点偏好就去掉地点项，成色项始终有效。
 */
public enum ScoreComponent {

    PRICE("价格"),
    CONDITION("成色"),
    LOCATION("地点");

    private final String label;

    ScoreComponent(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}

package campusloop.domain;

import java.math.BigDecimal;

/**
 * 商品成色三档。
 *
 * <p>{@link #score()} 是匹配打分使用的成色分，属于人为约定的映射，与真实商品质量没有关系， 也不代表市场价值。整套映射集中在本枚举，是唯一来源。
 * 成色不代替缺陷说明：声明有缺陷时必须另行填写缺陷描述。
 */
public enum ConditionGrade {
  LIKE_NEW("近新", new BigDecimal("1.0")),
  GOOD("良好", new BigDecimal("0.8")),
  USABLE("可用", new BigDecimal("0.6"));

  private final String label;
  private final BigDecimal score;

  ConditionGrade(String label, BigDecimal score) {
    this.label = label;
    this.score = score;
  }

  public String label() {
    return label;
  }

  public static ConditionGrade fromLabel(String label) {
    for (ConditionGrade grade : values()) if (grade.label.equals(label)) return grade;
    throw new IllegalArgumentException("成色值无效");
  }

  // 成色分，取值范围 (0, 1]，仅用于匹配排序。
  public BigDecimal score() {
    return score;
  }
}

package campusloop.application;

import java.math.BigDecimal;
import java.util.Set;

// 可分享的查询条件；排序与分类采用固定清单，查询值通过JDBC参数绑定。
public record CatalogQuery(
    String keyword,
    String category,
    String campus,
    BigDecimal budget,
    String condition,
    String sort,
    int page,
    boolean favorites,
    boolean mine,
    String deliveryMethod) {
  public static final Set<String> CATEGORIES =
      Set.of("", "digital", "books", "life", "sports", "other");

  public CatalogQuery {
    keyword = keyword == null ? "" : keyword.trim();
    if (keyword.length() > 80) throw new BusinessException(400, "搜索内容请控制在80个字以内。");
    if (!CATEGORIES.contains(category)) throw new BusinessException(400, "请选择有效的商品分类。");
    if (!Set.of("", "虎溪校区", "沙坪坝校区").contains(campus))
      throw new BusinessException(400, "请选择有效的校区。");
    if (budget != null
        && (budget.signum() <= 0
            || budget.compareTo(new BigDecimal("99999999.99")) > 0
            || budget.scale() > 2)) throw new BusinessException(400, "预算应为大于0的金额，最多保留两位小数。");
    if (!Set.of("", "近新", "良好", "可用").contains(condition))
      throw new BusinessException(400, "请选择有效的成色。");
    if (!Set.of("latest", "relevance", "price-low", "price-high", "preferred").contains(sort))
      throw new BusinessException(400, "请选择有效的排序方式。");
    if ("preferred".equals(sort) && (favorites || mine))
      throw new BusinessException(400, "请在闲置集市使用偏好排序。");
    if (!Set.of("", "PICKUP", "COURIER").contains(deliveryMethod))
      throw new BusinessException(400, "请选择有效的交易方式。");
    if (page < 1 || page > 10000) throw new BusinessException(400, "页码超出范围。");
  }
}

package campusloop.application;

import java.math.BigDecimal;
import java.util.Set;

// 发布与重新提交共用内容校验，页面和HTTP直调都经过这一入口。
public record ListingDraft(
    String title,
    String category,
    String campus,
    String pickup,
    BigDecimal price,
    String condition,
    String description,
    String defects,
    String deliveryModes,
    String model) {
  public ListingDraft(
      String title,
      String category,
      String campus,
      String pickup,
      BigDecimal price,
      String condition,
      String description,
      String defects,
      String deliveryModes) {
    this(
        title, category, campus, pickup, price, condition, description, defects, deliveryModes, "");
  }

  public ListingDraft(
      String title,
      String category,
      String campus,
      String pickup,
      BigDecimal price,
      String condition,
      String description,
      String defects) {
    this(title, category, campus, pickup, price, condition, description, defects, "PICKUP", "");
  }

  public ListingDraft {
    title = clean(title);
    category = clean(category);
    campus = clean(campus);
    pickup = clean(pickup);
    condition = clean(condition);
    description = clean(description);
    defects = clean(defects);
    deliveryModes = clean(deliveryModes);
    model = clean(model);
    if (model.length() > 60 || model.codePoints().anyMatch(Character::isISOControl))
      throw new BusinessException(422, "型号最多填写60个字，请使用单行文字。");
    if (!Set.of("PICKUP", "COURIER", "BOTH").contains(deliveryModes))
      throw new BusinessException(422, "请选择支持的交易方式。");
    if (title.isEmpty() || title.length() > 80) throw new BusinessException(422, "商品名称请填写1—80个字。");
    if (category.isEmpty() || !CatalogQuery.CATEGORIES.contains(category))
      throw new BusinessException(422, "请选择商品分类。");
    if (!Set.of("虎溪校区", "沙坪坝校区").contains(campus)) throw new BusinessException(422, "请选择商品所在校区。");
    if ((pickup.isEmpty() && !"COURIER".equals(deliveryModes)) || pickup.length() > 80)
      throw new BusinessException(422, "支持自提时，请填写1—80字的自提地点。");
    if (!Set.of("近新", "良好", "可用").contains(condition)) throw new BusinessException(422, "请选择商品成色。");
    if (price == null
        || price.signum() <= 0
        || price.scale() > 2
        || price.compareTo(new BigDecimal("99999999.99")) > 0)
      throw new BusinessException(422, "价格请填写0.01—99999999.99元，最多保留两位小数。");
    if (description.isEmpty() || description.length() > 3000)
      throw new BusinessException(422, "商品描述请填写1—3000个字。");
    if (defects.length() > 500) throw new BusinessException(422, "瑕疵说明最多填写500个字。");
  }

  private static String clean(String value) {
    return value == null ? "" : value.strip();
  }
}

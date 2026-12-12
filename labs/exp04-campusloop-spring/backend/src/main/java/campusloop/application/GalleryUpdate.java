package campusloop.application;

import java.util.*;

// 保留项来自当前商品，新增项来自本次服务器上传；页面排序只传引用令牌。
public record GalleryUpdate(List<String> retained, List<String> uploaded, List<String> order) {
  public static final int MAX_PHOTOS = 6;

  public GalleryUpdate {
    retained = List.copyOf(retained);
    uploaded = List.copyOf(uploaded);
    order = List.copyOf(order);
  }

  public static List<String> validate(List<String> images) {
    var result = List.copyOf(images);
    if (result.isEmpty() || result.size() > MAX_PHOTOS)
      throw new BusinessException(422, "商品照片请保留1—6张。");
    if (new HashSet<>(result).size() != result.size())
      throw new BusinessException(422, "同一张商品照片请保留一次。");
    for (String path : result)
      if (!path.matches("media/[a-f0-9-]{36}\\.png|assets/images/[a-zA-Z0-9_-]+\\.(jpg|png)"))
        throw new BusinessException(422, "商品照片引用无效，请重新选择。");
    return result;
  }

  // 按前端提供的索引保留旧图，再将新图追加到最终顺序。
  public List<String> resolve(List<String> current) {
    if (new HashSet<>(retained).size() != retained.size()
        || !new HashSet<>(current).containsAll(retained))
      throw new BusinessException(422, "保留的照片已变化，请刷新后重新选择。");
    // 旧图按路径标识，新图按本次上传顺序标识，最终路径由服务器解析。
    Map<String, String> references = new LinkedHashMap<>();
    for (String image : retained) references.put("old:" + image, image);
    for (int index = 0; index < uploaded.size(); index++)
      references.put("new:" + index, uploaded.get(index));
    if (order.isEmpty()) return validate(new ArrayList<>(references.values()));
    // 排序必须完整覆盖选中的照片，每个引用只能出现一次。
    if (order.size() != references.size()
        || new HashSet<>(order).size() != order.size()
        || !references.keySet().equals(new HashSet<>(order)))
      throw new BusinessException(422, "照片排序已变化，请核对后重新提交。");
    return validate(order.stream().map(references::get).toList());
  }
}

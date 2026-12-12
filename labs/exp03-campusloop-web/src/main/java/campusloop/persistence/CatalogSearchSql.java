package campusloop.persistence;

import campusloop.search.CatalogSearch;
import java.util.ArrayList;
import java.util.List;

// 列表、计数与排序共享检索计划，商品可见范围继续由仓储中的业务谓词限定。
final class CatalogSearchSql {
  private CatalogSearchSql() {}

  // 关键词组之间取交集；同一组的同义叫法可命中标题、型号或描述中的任意一处。
  static String matches(CatalogSearch search, List<Object> parameters) {
    List<String> groups = new ArrayList<>();
    for (var forms : search.terms())
      groups.add(
          "("
              + contains("l.search_title", forms, parameters)
              + " OR "
              + contains("l.search_model", forms, parameters)
              + " OR "
              + contains("l.search_description", forms, parameters)
              + ")");
    return groups.isEmpty() ? "1=1" : String.join(" AND ", groups);
  }

  // 准确名称及型号优先于短语和描述命中，同层级用发布时间与编号稳定排序。
  static String relevance(CatalogSearch search, List<Object> parameters) {
    if (search.terms().isEmpty()) return "l.published_at DESC,l.id DESC";
    parameters.add(search.phrase());
    parameters.add(search.phrase());
    parameters.add(pattern(search.phrase()));
    parameters.add(pattern(search.phrase()));
    List<String> titleGroups = new ArrayList<>();
    for (var forms : search.terms()) titleGroups.add("(" + core(forms, parameters) + ")");
    String tier =
        "CASE WHEN l.search_title=? OR l.search_model=? THEN 0 WHEN l.search_title LIKE ? ESCAPE"
            + " '!' OR l.search_model LIKE ? ESCAPE '!' THEN 1 WHEN "
            + String.join(" AND ", titleGroups)
            + " THEN 2 ELSE 3 END";
    List<String> titleCount = new ArrayList<>();
    for (var forms : search.terms())
      titleCount.add("CASE WHEN " + core(forms, parameters) + " THEN 1 ELSE 0 END");
    // 标题与型号优先，先比较命中层级及覆盖词数，最后用时间和编号稳定分页。
    return tier + ",(" + String.join("+", titleCount) + ") DESC,l.published_at DESC,l.id DESC";
  }

  private static String core(List<String> forms, List<Object> parameters) {
    return "("
        + contains("l.search_title", forms, parameters)
        + " OR "
        + contains("l.search_model", forms, parameters)
        + ")";
  }

  private static String contains(String column, List<String> forms, List<Object> parameters) {
    List<String> choices = new ArrayList<>();
    for (String form : forms) {
      choices.add(column + " LIKE ? ESCAPE '!'");
      parameters.add(pattern(form));
    }
    return "(" + String.join(" OR ", choices) + ")";
  }

  private static String pattern(String text) {
    return "%" + text.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
  }
}

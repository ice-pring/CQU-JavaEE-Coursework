package campusloop.persistence;

import campusloop.application.BusinessException;
import campusloop.authorization.ScopePolicies;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

// 页面计数、明细和导出复用相同参数化条件，避免筛选口径逐步分叉。
public final class ReadSelection {
  public record Selected(String where, List<Object> arguments) {
    public Selected {
      arguments = List.copyOf(arguments);
    }
  }

  private ReadSelection() {}

  public static void validateOrders(String side, String state, String keyword) {
    if (!Set.of("all", "buying", "selling", "personal").contains(side)
        || !Set.of(
                "all",
                "ongoing",
                "REQUESTED",
                "WAITING_HANDOVER",
                "WAITING_CONFIRMATION",
                "COMPLETED",
                "CANCELLED",
                "EXPIRED")
            .contains(state)) throw new BusinessException(400, "订单筛选条件无效。");
    if (keyword.length() > 80) throw new BusinessException(400, "订单搜索最多输入80个字。");
  }

  public static void validateAudit(String keyword, String result) {
    if (keyword.length() > 80
        || !Set.of("all", "SUCCESS", "DENIED", "PREVIEW", "REJECTED").contains(result))
      throw new BusinessException(400, "审计筛选条件无效。");
  }

  // 买入、卖出与管理查阅共用筛选构造，始终叠加当前授权范围后再统计或导出。
  // 列表与导出共用订单筛选条件，保证相同查询下看到和导出的范围一致。
  public static Selected orders(
      ScopePolicies.Predicate scope,
      long actor,
      String side,
      String state,
      String keyword,
      boolean oversight) {
    validateOrders(side, state, keyword);
    String where = " WHERE ";
    List<Object> arguments = new ArrayList<>();
    if ("selling".equals(side)) {
      where += "seller_id=?";
      arguments.add(actor);
    } else if ("buying".equals(side)) {
      where += "buyer_id=?";
      arguments.add(actor);
    } else if (oversight && !"personal".equals(side)) where += "TRUE";
    else {
      where += "(buyer_id=? OR seller_id=?)";
      arguments.add(actor);
      arguments.add(actor);
    }
    where += " AND " + scope.sql();
    arguments.addAll(scope.parameters());
    if (!keyword.isBlank()) {
      where += " AND LOWER(snapshot_title) LIKE ? ESCAPE '!'";
      arguments.add(literal(keyword));
    }
    if ("ongoing".equals(state)) where += " AND status NOT IN ('COMPLETED','CANCELLED','EXPIRED')";
    else if (!"all".equals(state)) {
      where += " AND status=?";
      arguments.add(state);
    }
    return new Selected(where, arguments);
  }

  public static Selected audit(
      ScopePolicies.Predicate scope, String keyword, String result, Long id) {
    validateAudit(keyword, result);
    String where = " WHERE " + scope.sql();
    List<Object> arguments = new ArrayList<>(scope.parameters());
    if (id != null) {
      where += " AND a.id=?";
      arguments.add(id);
    } else {
      if (!"all".equals(result)) {
        where += " AND a.result=?";
        arguments.add(result);
      }
      if (!keyword.isBlank()) {
        where += " AND (LOWER(a.summary) LIKE ? ESCAPE '!' OR LOWER(a.action) LIKE ? ESCAPE '!')";
        arguments.add(literal(keyword));
        arguments.add(literal(keyword));
      }
    }
    return new Selected(where, arguments);
  }

  // 把用户输入按字面值匹配，避免百分号和下划线扩大关键词范围。
  private static String literal(String value) {
    return "%"
        + value
            .toLowerCase(java.util.Locale.ROOT)
            .replace("!", "!!")
            .replace("%", "!%")
            .replace("_", "!_")
        + "%";
  }
}

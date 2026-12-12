package campusloop.authorization;

import campusloop.application.BusinessException;
import java.util.Set;

// 授权项把权限与数据范围绑定；构造时限定范围类型及指定商品的引用格式。
public record Grant(String role, Permission permission, String scope, String reference) {
  public Grant {
    reference = reference == null ? "" : reference.strip();
    if (scope == null || !Set.of("OWN", "CAMPUS", "ITEM", "ALL").contains(scope))
      throw new BusinessException(422, "请选择有效的数据范围。");
    if ("SYSTEM".equals(permission.kind()) && !"ALL".equals(scope))
      throw new BusinessException(422, "系统级治理权限使用全部范围。");
    if ("ITEM".equals(scope)) {
      if (!Set.of("LISTING", "ORDER", "AUDIT").contains(permission.kind())
          || !reference.matches("[1-9][0-9]{0,17}"))
        throw new BusinessException(422, "指定商品范围需要填写有效商品编号，并选择商品、订单或审计权限。");
    } else if (!reference.isEmpty()) throw new BusinessException(422, "只有指定商品范围需要填写商品编号。");
  }

  public String getPermissionCode() {
    return permission.code();
  }

  public String getPermissionLabel() {
    return permission.getLabel();
  }

  public String getScope() {
    return scope;
  }

  public String getReference() {
    return reference;
  }

  public String getScopeLabel() {
    return switch (scope) {
      case "OWN" -> "本人相关";
      case "CAMPUS" -> "被管理校区";
      case "ITEM" -> "指定商品 #" + reference;
      default -> "全部目标";
    };
  }
}

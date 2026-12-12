package campusloop.jobs;

import campusloop.application.BusinessException;
import campusloop.authorization.Permission;

// 导出动作权限与实际行数据权限分别表达。
public enum ReportKind {
  TRADES("交易记录", Permission.ORDER_READ),
  AUDIT("审计摘要", Permission.AUDIT);
  private final String label;
  private final Permission permission;

  ReportKind(String label, Permission permission) {
    this.label = label;
    this.permission = permission;
  }

  public String getLabel() {
    return label;
  }

  public Permission readPermission() {
    return permission;
  }

  public static ReportKind parse(String value) {
    try {
      return valueOf(value);
    } catch (IllegalArgumentException invalid) {
      throw new BusinessException(400, "请选择有效的导出类型。");
    }
  }
}

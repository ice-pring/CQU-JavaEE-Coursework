package campusloop.authorization;

import campusloop.application.BusinessException;

// 内置权限编码与目标语义固定，授权范围保存在角色的具体授权记录中。
public enum Permission {
  LISTING_PUBLISH("listing:publish", "发布商品", "LISTING"),
  LISTING_READ("listing:read", "查看受限商品", "LISTING"),
  LISTING_EDIT("listing:edit", "管理商品内容", "LISTING"),
  REVIEW_READ("review:read", "查看审核商品", "LISTING"),
  REVIEW_WRITE("review:write", "处理商品审核", "LISTING"),
  ORDER_CREATE("order:create", "发起交易", "ORDER"),
  ORDER_READ("order:read", "查看订单", "ORDER"),
  ORDER_ACCEPT("order:accept", "接受交易", "ORDER"),
  ORDER_HANDOVER("order:handover", "交付商品", "ORDER"),
  ORDER_CONFIRM("order:confirm", "确认收货", "ORDER"),
  ORDER_CANCEL("order:cancel", "取消交易", "ORDER"),
  FEEDBACK("order:feedback", "填写成交评价", "ORDER"),
  PERSONAL("personal:manage", "管理个人空间", "USER"),
  IAM("iam:manage", "治理角色与权限", "SYSTEM"),
  ACCOUNT("account:manage", "管理账户状态", "USER"),
  AUDIT("audit:read", "查看审计记录", "AUDIT"),
  SYSTEM_READ("system:read", "查看运行状态", "SYSTEM"),
  SYSTEM_OPERATE("system:operate", "执行运行维护", "SYSTEM"),
  REPORT_MANAGE("report:manage", "管理本人导出任务", "USER"),
  REPORT_EXPORT("report:export", "导出授权记录", "SYSTEM"),
  CONVERSATION_READ("chat:read", "查看本人商品咨询", "USER"),
  CONVERSATION_SEND("chat:send", "发送商品咨询消息", "USER");
  private final String code, label, kind;

  Permission(String code, String label, String kind) {
    this.code = code;
    this.label = label;
    this.kind = kind;
  }

  public String code() {
    return code;
  }

  public String getCode() {
    return code;
  }

  public String getLabel() {
    return label;
  }

  public String kind() {
    return kind;
  }

  public String getKind() {
    return kind;
  }

  public static Permission from(String code) {
    for (var value : values()) if (value.code.equals(code)) return value;
    throw new BusinessException(422, "权限编码无效，请从页面提供的权限中选择。");
  }
}

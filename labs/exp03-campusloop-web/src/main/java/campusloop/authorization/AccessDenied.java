package campusloop.authorization;

import campusloop.application.BusinessException;

// 拒绝携带实际经过的规则轨迹，供请求边界独立记录拒绝审计。
public final class AccessDenied extends BusinessException {
  private static final long serialVersionUID = 1L;
  private final AuthorizationEngine.Decision decision;
  private final Permission permission;
  private final AccessTarget target;

  public AccessDenied(
      AuthorizationEngine.Decision decision, Permission permission, AccessTarget target) {
    super(403, decision.reason());
    this.decision = decision;
    this.permission = permission;
    this.target = target;
  }

  public AuthorizationEngine.Decision decision() {
    return decision;
  }

  public Permission permission() {
    return permission;
  }

  public AccessTarget target() {
    return target;
  }
}

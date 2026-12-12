package cn.cqupulse.crawler.guard;

/**
 * 安全与合规守卫校验结论（不可变值对象），由 {@link SsrfUrlGuard} 与 {@link RobotsPolicyGuard} 统一产出。
 * {@code code} 放行固定为 {@code "ALLOWED"}，阻断按原因细分（如 {@code SSRF_*} / {@code ROBOTS_*}）用于审计与策略终态迁移。
 */
public record GuardResult(boolean allowed, String code, String reason) {
  public static GuardResult allow(String reason) {
    return new GuardResult(true, "ALLOWED", reason);
  }

  public static GuardResult block(String code, String reason) {
    return new GuardResult(false, code, reason);
  }
}

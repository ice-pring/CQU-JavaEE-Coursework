package cn.cqupulse.config;

import cn.cqupulse.persistence.AdminRepository;
import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 应用与爬虫合规外部化配置属性（前缀 {@code cqupulse.*}）。
 * 内置 {@link #validateProductionSafety()} 生产模式 Fail-Fast 守卫，在 {@code productionMode=true} 时阻断默认演示口令上线。
 */
@ConfigurationProperties(prefix = "cqupulse")
public record CQUPulseProperties(
    String dataRoot,
    boolean scheduleEnabled,
    long scheduleIntervalMs,
    boolean bootstrapCrawl,
    long defaultMinIntervalMs,
    int connectTimeoutMs,
    int readTimeoutMs,
    int maxRetries,
    int maxResponseBytes,
    int maxImageBytes,
    String userAgent,
    String allowedHostSuffix,
    boolean productionMode,
    String adminUsername,
    String adminPassword) {

  /** 教学演示默认管理员口令，生产模式启动时严禁沿用 */
  private static final String DEMO_DEFAULT_PASSWORD = "Demo123!";

  /**
   * 生产模式（{@code productionMode == true}）启动期 Fail-Fast 守卫：
   * 阻断空口令或默认演示口令，并委托 {@link AdminRepository#validatePasswordPolicy} 校验复杂度。
   */
  public void validateProductionSafety() {
    if (!productionMode) return;
    if (adminPassword == null || adminPassword.isBlank() || DEMO_DEFAULT_PASSWORD.equals(adminPassword)) {
      throw new IllegalStateException(
          "生产模式（cqupulse.production-mode=true）禁止使用默认演示管理员口令，请通过环境变量 CQUPULSE_ADMIN_PASSWORD 注入高强度口令。");
    }
    AdminRepository.validatePasswordPolicy(adminUsername, adminPassword);
  }

  /** 解析并归一化数据根目录绝对路径，未配置时默认落盘至 {@code .runtime/data}。 */
  public Path dataDirectory() {
    return Path.of(dataRoot == null || dataRoot.isBlank() ? ".runtime/data" : dataRoot)
        .toAbsolutePath()
        .normalize();
  }

  /** 返回新闻插图本地缓存目录（{@code {dataDirectory}/media}）。 */
  public Path mediaDirectory() {
    return dataDirectory().resolve("media");
  }
}

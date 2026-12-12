package cn.cqupulse.crawler.guard;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * SSRF（服务端请求伪造）纵深防护守卫，供 {@link RobotsPolicyGuard}、{@code JdkHttpFetcher}（逐跳重定向）及演练接口共用。
 * 依次执行六重校验：URI 语法、{@code http/https} 协议、禁用 {@code userinfo}、拦截本机/IP 字面量、
 * 校内根域与后缀白名单（仅 80/443 端口），以及可选 DNS 全量解析排查私有/回环/链路本地/组播地址。
 */
public final class SsrfUrlGuard {
  private final String allowedSuffix;
  private final String allowedApex;
  private final boolean resolveDns;

  public SsrfUrlGuard(String allowedHostSuffix) {
    this(allowedHostSuffix, true);
  }

  /** 构造守卫；{@code allowedHostSuffix} 为空回退 {@code ".cqu.edu.cn"}，{@code resolveDns=false} 用于纯离线静态校验。 */
  public SsrfUrlGuard(String allowedHostSuffix, boolean resolveDns) {
    String suffix = (allowedHostSuffix == null || allowedHostSuffix.isBlank())
        ? ".cqu.edu.cn" : allowedHostSuffix.trim().toLowerCase(Locale.ROOT);
    // 强制补齐前导点，确保匹配落在完整 DNS 标签边界，防 "badcqu.edu.cn" 前缀绕过
    if (!suffix.startsWith(".")) suffix = "." + suffix;
    this.allowedSuffix = suffix;
    this.allowedApex = suffix.substring(1);
    this.resolveDns = resolveDns;
  }

  /** 执行全套 SSRF 校验；任一防线未通过立即返回对应 {@code SSRF_*} 阻断结论。 */
  public GuardResult check(String rawUrl) {
    if (rawUrl == null || rawUrl.isBlank()) {
      return GuardResult.block("SSRF_EMPTY_URL", "目标地址为空，已拒绝请求。");
    }
    URI uri;
    try {
      uri = URI.create(rawUrl.trim());
    } catch (IllegalArgumentException ex) {
      return GuardResult.block("SSRF_INVALID_URI", "目标 URL 语法非法：" + ex.getMessage());
    }
    // 防线 1：协议白名单（阻断 file://、gopher://、ftp:// 等）
    String scheme = uri.getScheme();
    if (scheme == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
      return GuardResult.block("SSRF_UNSUPPORTED_SCHEME", "仅允许 http/https 协议，已拦截：" + scheme);
    }
    // 防线 2：禁止 userinfo 凭据段，防 @ 符号主机名解析歧义绕过
    if (uri.getUserInfo() != null) {
      return GuardResult.block("SSRF_USERINFO_FORBIDDEN", "禁止携带 URL 凭据段，已拦截潜在混淆攻击。");
    }
    String host = uri.getHost();
    if (host == null || host.isBlank()) {
      return GuardResult.block("SSRF_MISSING_HOST", "URL 缺少合法主机名。");
    }
    // 防线 3：拦截本机、局域网 mDNS 与 IPv4/IPv6 字面量直连
    String lowerHost = host.toLowerCase(Locale.ROOT);
    if ("localhost".equals(lowerHost) || lowerHost.endsWith(".local") || isNumericLiteral(lowerHost)) {
      return GuardResult.block("SSRF_PRIVATE_HOST", "禁止访问本机或 IP 直连地址：" + lowerHost);
    }
    // 防线 4：校内域名白名单（精确匹配根域或带点子域）
    if (!lowerHost.equals(allowedApex) && !lowerHost.endsWith(allowedSuffix)) {
      return GuardResult.block("SSRF_HOST_NOT_ALLOWED",
          "目标域名 " + lowerHost + " 不在重庆大学校内白名单（*" + allowedSuffix + "）内，已拦截。");
    }
    // 防线 5：端口白名单，防止探测校内非 Web 服务端口
    int port = uri.getPort();
    if (port != -1 && port != 80 && port != 443) {
      return GuardResult.block("SSRF_PORT_FORBIDDEN", "仅允许标准 80/443 Web 端口，已拦截端口：" + port);
    }
    // 防线 6：排查 DNS 返回的全部 A/AAAA 记录，拦截内网私有、回环及云元数据（169.254.x）地址
    if (resolveDns) {
      try {
        for (InetAddress address : InetAddress.getAllByName(lowerHost)) {
          if (address.isAnyLocalAddress()
              || address.isLoopbackAddress()
              || address.isLinkLocalAddress()
              || address.isSiteLocalAddress()
              || address.isMulticastAddress()) {
            return GuardResult.block("SSRF_PRIVATE_IP",
                "域名 " + lowerHost + " 解析至非公网地址 " + address.getHostAddress() + "，已阻断。");
          }
        }
      } catch (UnknownHostException ignored) {
        // 离线或 DNS 临时抖动交由下载层处理，避免误报为内网 IP
      }
    }
    return GuardResult.allow("域名 " + lowerHost + " 通过校内白名单与安全协议校验。");
  }

  private static boolean isNumericLiteral(String host) {
    return host.matches("\\d+\\.\\d+\\.\\d+\\.\\d+") || host.contains(":");
  }
}

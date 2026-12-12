package cn.cqupulse.crawler.guard;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 遵循 RFC 9309 的 {@code robots.txt} 协议解析与合规守卫，与 {@link SsrfUrlGuard} 组成在线采集双层门禁。
 * 安全不变量：拉取远端 {@code /robots.txt} 前必须先通过 SSRF 校验防内网探测；按 {@code scheme://host} 缓存 6 小时，
 * 采用最长前缀匹配（等长时 {@code Allow} 优先），并将 401/403 保守视为全站禁止（{@code Disallow: /}）。
 */
public final class RobotsPolicyGuard {
  /** 单源站缓存的 {@code robots.txt} 规则快照（网络异常时 {@code httpStatus = -1}）。 */
  public record RobotsRuleSet(String host, int httpStatus, List<String> disallowPrefixes,
      List<String> allowPrefixes, String rawPreview, long loadedAtMillis) {
    /** 依 RFC 9309 最长前缀匹配判定路径是否允许抓取（未命中 Disallow 放行；等长时 Allow 胜出）。 */
    public boolean isPathAllowed(String path) {
      String target = (path == null || path.isEmpty()) ? "/" : path;
      int bestAllow = -1;
      for (String prefix : allowPrefixes) {
        if (!prefix.isEmpty() && target.startsWith(prefix)) {
          bestAllow = Math.max(bestAllow, prefix.length());
        }
      }
      int bestDisallow = -1;
      for (String prefix : disallowPrefixes) {
        if (!prefix.isEmpty() && target.startsWith(prefix)) {
          bestDisallow = Math.max(bestDisallow, prefix.length());
        }
      }
      // 未命中 Disallow 直接放行；同时命中时按 RFC 9309 等长由 Allow 胜出
      if (bestDisallow < 0) return true;
      return bestAllow >= bestDisallow;
    }
  }

  /** 规则集缓存 TTL（6 小时），兼顾站点策略更新时效与礼貌拉取频率 */
  private static final long CACHE_TTL_MS = Duration.ofHours(6).toMillis();
  private final HttpClient client;
  private final String userAgent;
  private final SsrfUrlGuard ssrfGuard;
  private final Map<String, RobotsRuleSet> cache = new ConcurrentHashMap<>();

  public RobotsPolicyGuard(HttpClient client, String userAgent, SsrfUrlGuard ssrfGuard) {
    this.client = client;
    this.userAgent = userAgent;
    this.ssrfGuard = ssrfGuard;
  }

  /** 串联执行 SSRF 校验与 {@code robots.txt} 路径合规检查（拦截时返回 {@code SSRF_*} 或 {@code ROBOTS_DISALLOWED}）。 */
  public GuardResult check(String targetUrl) {
    // 安全不变量：必须先拦截 SSRF，禁止未校验目标安全性就拉取其 /robots.txt
    GuardResult ssrf = ssrfGuard.check(targetUrl);
    if (!ssrf.allowed()) return ssrf;
    URI uri = URI.create(targetUrl.trim());
    String hostKey = uri.getScheme().toLowerCase(Locale.ROOT) + "://" + uri.getHost().toLowerCase(Locale.ROOT);
    RobotsRuleSet rules = loadOrCached(hostKey, uri.getHost().toLowerCase(Locale.ROOT));
    String path = (uri.getRawPath() == null || uri.getRawPath().isEmpty()) ? "/" : uri.getRawPath();
    if (!rules.isPathAllowed(path)) {
      return GuardResult.block("ROBOTS_DISALLOWED",
          "站点 " + rules.host() + " 的 robots.txt 声明禁止抓取路径 " + path
              + "（规则：" + String.join(", ", rules.disallowPrefixes()) + "），已遵守协议跳过。");
    }
    if (rules.httpStatus() == 200) {
      return GuardResult.allow("站点 " + rules.host() + " 的 robots.txt 允许访问路径 " + path + "。");
    }
    return GuardResult.allow("站点 " + rules.host() + " 未配置限制性 robots.txt（HTTP " + rules.httpStatus() + "），允许礼貌抓取。");
  }

  /** 注入合成 {@code robots.txt} 策略至本地缓存，用于离线合规演示与单元测试。 */
  public void putSyntheticPolicy(String schemeHost, String host, String robotsText) {
    cache.put(schemeHost.toLowerCase(Locale.ROOT), parse(host, 200, robotsText));
  }

  /** 读取未过期的缓存规则集，缺失或超过 6 小时 TTL 时回源拉取刷新。 */
  private RobotsRuleSet loadOrCached(String schemeHost, String host) {
    long now = System.currentTimeMillis();
    RobotsRuleSet existing = cache.get(schemeHost);
    if (existing != null && now - existing.loadedAtMillis() < CACHE_TTL_MS) {
      return existing;
    }
    RobotsRuleSet fetched = fetchRobots(schemeHost, host);
    cache.put(schemeHost, fetched);
    return fetched;
  }

  /** 拉取源站 {@code /robots.txt}：200 正常解析，401/403 按全站禁止处理，404 及网络异常默认放行。 */
  private RobotsRuleSet fetchRobots(String schemeHost, String host) {
    String robotsUrl = schemeHost + "/robots.txt";
    try {
      HttpRequest req = HttpRequest.newBuilder(URI.create(robotsUrl))
          .timeout(Duration.ofSeconds(6))
          .header("User-Agent", userAgent)
          .GET()
          .build();
      HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
      if (resp.statusCode() == 200) {
        return parse(host, 200, resp.body());
      }
      // 按 RFC 9309 §2.3.1.3：401/403 无法读取策略时保守按全站禁止处理
      if (resp.statusCode() == 401 || resp.statusCode() == 403) {
        return new RobotsRuleSet(host, resp.statusCode(), List.of("/"), List.of(),
            "HTTP " + resp.statusCode() + " (RFC 9309 full disallow)", System.currentTimeMillis());
      }
      return new RobotsRuleSet(host, resp.statusCode(), List.of(), List.of(), "", System.currentTimeMillis());
    } catch (Exception ex) {
      return new RobotsRuleSet(host, -1, List.of(), List.of(), ex.getMessage(), System.currentTimeMillis());
    }
  }

  /** 解析适用于通配（{@code *}）或含 {@code cqupulse} 的 User-Agent 规则段，自动剥离 {@code #} 注释。 */
  public static RobotsRuleSet parse(String host, int status, String content) {
    List<String> disallow = new ArrayList<>();
    List<String> allow = new ArrayList<>();
    if (content != null) {
      // 标记当前解析游标是否处于适用于本爬虫的 User-Agent 规则段内
      boolean applies = false;
      for (String rawLine : content.split("\\r?\\n")) {
        // 按 RFC 9309 剥离 '#' 及之后的行内注释
        String line = rawLine.split("#", 2)[0].trim();
        if (line.isEmpty()) continue;
        int colon = line.indexOf(':');
        if (colon < 0) continue;
        String key = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
        String val = line.substring(colon + 1).trim();
        if ("user-agent".equals(key)) {
          String agent = val.toLowerCase(Locale.ROOT);
          applies = "*".equals(agent) || agent.contains("cqupulse");
        } else if (applies && "disallow".equals(key) && !val.isEmpty()) {
          disallow.add(val);
        } else if (applies && "allow".equals(key) && !val.isEmpty()) {
          allow.add(val);
        }
      }
    }
    String preview = content == null ? "" : content.substring(0, Math.min(200, content.length()));
    return new RobotsRuleSet(host, status, List.copyOf(disallow), List.copyOf(allow), preview, System.currentTimeMillis());
  }
}

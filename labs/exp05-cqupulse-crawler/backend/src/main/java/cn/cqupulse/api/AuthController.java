package cn.cqupulse.api;

import cn.cqupulse.persistence.AdminRepository;
import cn.cqupulse.persistence.AdminRepository.AdminAccount;
import cn.cqupulse.persistence.ReaderRepository;
import cn.cqupulse.service.AuthRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 统一账号会话认证控制器（Spring Security RBAC 入口）。
 * 支撑游客初始化 CSRF、{@code ROLE_READER} 自助注册及管理员/读者登录；
 * 内置滑动窗口防暴破限流、登录成功 Session ID / CSRF 令牌轮换及匿名收藏无缝合并（登出由 Security 过滤器接管）。
 */
@RestController
@RequestMapping("/api/auth")
public final class AuthController {
  /** 登录请求 DTO（口令交由 {@link AdminRepository} 执行 PBKDF2 摘要核验）。 */
  public record LoginRequest(
      @NotBlank(message = "请输入账号") String username,
      @NotBlank(message = "请输入密码") String password) {}

  /** 读者注册请求 DTO（细粒度强口令复杂度与弱口令黑名单由 {@link AdminRepository#validatePasswordPolicy} 校验）。 */
  public record RegisterRequest(
      @NotBlank(message = "请输入账号或学号") @Size(min = 3, max = 32, message = "账号需为 3~32 位") String username,
      @Size(max = 32, message = "昵称最多 32 字") String displayName,
      @NotBlank(message = "请设置密码") @Size(min = 8, max = 64, message = "密码长度需 8~64 位") String password) {}

  private final AdminRepository adminRepository;
  private final ReaderRepository readerRepository;
  private final HttpSessionSecurityContextRepository contextRepository;
  private final SessionAuthenticationStrategy sessionStrategy;
  private final AuthRateLimiter rateLimiter;

  public AuthController(
      AdminRepository adminRepository,
      ReaderRepository readerRepository,
      HttpSessionSecurityContextRepository contextRepository,
      SessionAuthenticationStrategy sessionStrategy,
      AuthRateLimiter rateLimiter) {
    this.adminRepository = adminRepository;
    this.readerRepository = readerRepository;
    this.contextRepository = contextRepository;
    this.sessionStrategy = sessionStrategy;
    this.rateLimiter = rateLimiter;
  }

  /**
   * 查询当前浏览器会话认证状态、账号档案、未读提醒数与 CSRF 令牌（公开免登录，供首屏初始化凭据）。
   */
  @GetMapping("/session")
  public Map<String, Object> session(Authentication authentication, CsrfToken csrfToken) {
    Map<String, Object> result = new LinkedHashMap<>();
    // Spring Security 匿名过滤器可能注入 principal="anonymousUser" 的已认证匿名令牌，需显式排除
    boolean authenticated = authentication != null
        && authentication.isAuthenticated()
        && !"anonymousUser".equals(authentication.getPrincipal());
    result.put("authenticated", authenticated);
    if (authenticated) {
      String username = authentication.getName();
      AdminAccount account = adminRepository.findByUsername(username).orElse(null);
      result.put("username", username);
      result.put("displayName", account != null ? account.displayName() : username);
      result.put("role", account != null ? account.role() : "READER");
      result.put("unreadAlerts", readerRepository.countUnreadAlerts(username));
    }
    if (csrfToken != null) {
      result.put("csrfHeader", csrfToken.getHeaderName());
      result.put("csrfToken", csrfToken.getToken());
    }
    return result;
  }

  /**
   * 账号口令登录（适用于管理员与普通读者）：先执行防暴破限流（超限 429），
   * 校验失败统一返回 401 防账号枚举，通过后合并匿名收藏并建立轮换后的新会话。
   */
  @PostMapping("/login")
  public Map<String, Object> login(
      @Valid @RequestBody LoginRequest form,
      @RequestHeader(value = "X-Client-Id", required = false) String clientId,
      HttpServletRequest request,
      HttpServletResponse response,
      CsrfToken csrfToken) {
    // 采用「来源IP + 归一化账号」双维组合键限流，既防单 IP 撞库，也避免误伤同出口 NAT 下其他账号
    String throttleKey = (request.getRemoteAddr() == null ? "local" : request.getRemoteAddr())
        + ":" + (form.username() == null ? "" : form.username().trim().toLowerCase());
    rateLimiter.checkAllowed(throttleKey);
    AdminAccount account = adminRepository.authenticate(form.username(), form.password()).orElse(null);
    if (account == null) {
      rateLimiter.recordFailure(throttleKey);
      throw new ApiException(401, "INVALID_CREDENTIALS", "账号或密码不正确。");
    }
    rateLimiter.recordSuccess(throttleKey);
    // 将游客期以匿名 clientId 保存的书签无缝迁移至 user:{username} 云端空间
    readerRepository.mergeAnonymousBookmarks(clientId, account.username());
    return establishSession(account, request, response, csrfToken);
  }

  /**
   * 校园读者自助注册（固定授予 {@code ROLE_READER}），校验强口令、冲突转 409，
   * 成功后合并匿名收藏并自动建立已认证会话。
   */
  @PostMapping("/register")
  public Map<String, Object> register(
      @Valid @RequestBody RegisterRequest form,
      @RequestHeader(value = "X-Client-Id", required = false) String clientId,
      HttpServletRequest request,
      HttpServletResponse response,
      CsrfToken csrfToken) {
    try {
      AdminAccount account = adminRepository.registerReader(
          form.username(), form.displayName(), form.password(), LocalDateTime.now());
      readerRepository.mergeAnonymousBookmarks(clientId, account.username());
      return establishSession(account, request, response, csrfToken);
    } catch (IllegalStateException ex) {
      throw new ApiException(409, "USERNAME_EXISTS", ex.getMessage());
    }
  }

  /**
   * 按 Spring Security 6 规范创建全新 {@link SecurityContext} 并显式持久化，
   * 同时触发 Session ID 与 CSRF 令牌轮换以防会话固定并避免后续写操作 403。
   */
  private Map<String, Object> establishSession(AdminAccount account, HttpServletRequest request,
      HttpServletResponse response, CsrfToken fallbackCsrf) {
    // 凭证字段传入 null，认证完成后不在内存 SecurityContext 中保留明文或摘要口令
    Authentication auth = new UsernamePasswordAuthenticationToken(
        account.username(), null, List.of(new SimpleGrantedAuthority("ROLE_" + account.role())));
    // 触发 Session ID 轮换（防会话固定攻击）与 CSRF Token 刷新
    sessionStrategy.onAuthentication(auth, request, response);
    SecurityContext context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(auth);
    SecurityContextHolder.setContext(context);
    contextRepository.saveContext(context, request, response);

    // 优先取轮换后的新 CSRF Token，确保前端立即同步最新安全凭据
    CsrfToken fresh = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
    CsrfToken token = fresh != null ? fresh : fallbackCsrf;
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("authenticated", true);
    result.put("username", account.username());
    result.put("displayName", account.displayName());
    result.put("role", account.role());
    result.put("unreadAlerts", readerRepository.countUnreadAlerts(account.username()));
    if (token != null) {
      result.put("csrfHeader", token.getHeaderName());
      result.put("csrfToken", token.getToken());
    }
    return result;
  }
}

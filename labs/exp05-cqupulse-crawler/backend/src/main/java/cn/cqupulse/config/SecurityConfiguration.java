package cn.cqupulse.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;

/**
 * Spring Security 6 安全过滤链与 RBAC 权限隔离配置。
 * 基于服务端 {@code HttpSession} 与同步器 CSRF 令牌，按公开区、读者区（{@code READER}/{@code ADMIN}）
 * 及管理区（{@code ADMIN}）分级鉴权，并启用 Fail-Closed 默认拒绝与纵深安全响应头加固。
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {

  /** 服务端 HttpSession 安全上下文仓库（支持登出即时吊销）。 */
  @Bean
  HttpSessionSecurityContextRepository securityContextRepository() {
    return new HttpSessionSecurityContextRepository();
  }

  /** 服务端 HttpSession 同步器模式 CSRF 令牌仓库。 */
  @Bean
  HttpSessionCsrfTokenRepository csrfTokenRepository() {
    return new HttpSessionCsrfTokenRepository();
  }

  /**
   * 组合会话认证策略（Composite 模式）：登录通过后同步轮换 Session ID（防会话固定）并刷新 CSRF 令牌。
   */
  @Bean
  SessionAuthenticationStrategy sessionAuthenticationStrategy(HttpSessionCsrfTokenRepository tokens) {
    return new CompositeSessionAuthenticationStrategy(List.of(
        new ChangeSessionIdAuthenticationStrategy(),
        new CsrfAuthenticationStrategy(tokens)));
  }

  /** 声明全局 HTTP 安全过滤链（CSRF、安全响应头、RBAC 路由矩阵与 JSON 异常响应）。 */
  @Bean
  SecurityFilterChain securityFilterChain(
      HttpSecurity http,
      ObjectMapper json,
      HttpSessionSecurityContextRepository contexts,
      HttpSessionCsrfTokenRepository tokens) throws Exception {
    http.securityContext(ctx -> ctx.securityContextRepository(contexts))
        // 启用 CSRF 保护；仅对无需登录态的匿名本地客户端书签切换接口豁免
        .csrf(csrf -> csrf
            .csrfTokenRepository(tokens)
            .ignoringRequestMatchers("/api/articles/*/bookmark"))
        // 纯前后端分离 REST API：禁用浏览器弹窗 Basic 认证、默认 HTML 表单登录页与请求缓存重定向
        .httpBasic(AbstractHttpConfigurer::disable)
        .formLogin(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        // 纵深安全响应头加固：禁 MIME 嗅探、防点击劫持、限制 Referer 泄露并配置严格 CSP
        .headers(headers -> headers
            .contentTypeOptions(opt -> {})
            .frameOptions(frame -> frame.deny())
            .referrerPolicy(ref -> ref.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.SAME_ORIGIN))
            .contentSecurityPolicy(csp -> csp.policyDirectives(
                "default-src 'self'; img-src 'self' data: blob:; style-src 'self' 'unsafe-inline'; "
                    + "script-src 'self'; object-src 'none'; frame-ancestors 'none'")))
        // RBAC 细粒度路由访问控制矩阵
        .authorizeHttpRequests(rules -> rules
            // 放行容器内部错误分发与异步 SSE 回调分发，避免已授权 SSE 推送触发二次鉴权 401
            .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll()
            .requestMatchers(HttpMethod.GET,
                "/api/auth/session", "/api/articles", "/api/articles/**",
                "/api/sources/public", "/api/media/**", "/api/system/**").permitAll()
            .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/register", "/api/articles/*/bookmark").permitAll()
            .requestMatchers("/api/reader/**").hasAnyRole("READER", "ADMIN")
            .requestMatchers("/api/admin/**").hasRole("ADMIN")
            .requestMatchers(HttpMethod.POST, "/api/auth/logout").authenticated()
            // Fail-Closed：任何未显式授权的路径默认一律拒绝
            .anyRequest().denyAll())
        // 统一返回 JSON 格式的 401 / 403 错误体，供 Vue 前端拦截器精准识别登录失效或 CSRF 过期
        .exceptionHandling(ex -> ex
            .authenticationEntryPoint((req, res, authEx) -> {
              res.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
              res.setContentType(MediaType.APPLICATION_JSON_VALUE);
              res.setCharacterEncoding("UTF-8");
              json.writeValue(res.getOutputStream(),
                  Map.of("code", "LOGIN_REQUIRED", "message", "请先使用管理员账号登录爬虫控制台。"));
            })
            .accessDeniedHandler((req, res, denied) -> {
              res.setStatus(HttpServletResponse.SC_FORBIDDEN);
              res.setContentType(MediaType.APPLICATION_JSON_VALUE);
              res.setCharacterEncoding("UTF-8");
              // 区分 CSRF 令牌校验失败与普通角色越权，前端可据此自动静默刷新 CSRF 令牌
              boolean csrfErr = denied instanceof CsrfException;
              json.writeValue(res.getOutputStream(), Map.of(
                  "code", csrfErr ? "CSRF_INVALID" : "ACCESS_DENIED",
                  "message", csrfErr ? "安全凭据已过期，请刷新页面后重试。" : "当前账号无权访问管理接口。"));
            }))
        .logout(logout -> logout
            .logoutUrl("/api/auth/logout")
            .logoutSuccessHandler((req, res, auth) -> {
              res.setStatus(HttpServletResponse.SC_OK);
              res.setContentType(MediaType.APPLICATION_JSON_VALUE);
              res.setCharacterEncoding("UTF-8");
              json.writeValue(res.getOutputStream(), Map.of("loggedOut", true));
            }));
    return http.build();
  }
}

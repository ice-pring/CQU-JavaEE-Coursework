package campusloop.api;

import campusloop.authorization.GovernanceService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionIdListener;
import jakarta.servlet.http.HttpSessionListener;
import org.springframework.boot.web.servlet.ServletListenerRegistrationBean;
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

@Configuration(proxyBeanMethods = false)
class ApiSecurity {
  @Bean
  HttpSessionSecurityContextRepository securityContexts() {
    return new HttpSessionSecurityContextRepository();
  }

  @Bean
  HttpSessionCsrfTokenRepository csrfTokens() { return new HttpSessionCsrfTokenRepository(); }

  @Bean
  // 会话失效时同时清理在线标签页、权限预演和事件订阅。
  ServletListenerRegistrationBean<PresenceSessions> presenceSessions(PresenceRegistry presence, GovernanceService governance,
      MemberFeed feed) {
    return new ServletListenerRegistrationBean<>(new PresenceSessions(presence, governance, feed));
  }

  private record PresenceSessions(PresenceRegistry presence, GovernanceService governance, MemberFeed feed)
      implements HttpSessionListener, HttpSessionIdListener {
    @Override public void sessionDestroyed(HttpSessionEvent event) { leave(event.getSession().getId()); }
    @Override public void sessionIdChanged(HttpSessionEvent event, String oldId) { leave(oldId); }

    private void leave(String id) {
      presence.leave(id);
      governance.discardSession(id);
      feed.closeSession(id);
    }
  }

  @Bean
  SessionAuthenticationStrategy sessionAuthentication(HttpSessionCsrfTokenRepository tokens) {
    // 登录由JSON控制器处理，由同一策略负责轮换会话和清除登录前的CSRF凭据。
    return new CompositeSessionAuthenticationStrategy(java.util.List.of(
        new ChangeSessionIdAuthenticationStrategy(), new CsrfAuthenticationStrategy(tokens)));
  }

  @Bean
  SecurityFilterChain api(HttpSecurity http, ObjectMapper json,
      HttpSessionSecurityContextRepository contexts, HttpSessionCsrfTokenRepository tokens)
      throws Exception {
    http.securityContext(context -> context.securityContextRepository(contexts))
        .csrf(csrf -> csrf.csrfTokenRepository(tokens))
        .httpBasic(AbstractHttpConfigurer::disable)
        .formLogin(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .authorizeHttpRequests(rules -> rules
            // 异步派发是已进入控制器的流完成回调，首次订阅仍按校园用户校验。
            .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll()
            .requestMatchers(HttpMethod.GET, "/api/session").permitAll()
            .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/activate").permitAll()
            .requestMatchers(HttpMethod.GET, "/api/market/presence").hasRole("MEMBER")
            .requestMatchers("/api/me/**", "/api/listings", "/api/listings/random", "/api/orders", "/api/orders/**",
                "/api/conversations", "/api/conversations/**", "/api/members/**")
                .hasRole("MEMBER")
            .requestMatchers("/api/work/reviews", "/api/work/reviews/**").hasAnyRole("REVIEWER", "ADMIN")
            .requestMatchers("/api/work/roster", "/api/work/presence").hasRole("ADMIN")
            .requestMatchers("/api/work/admin/**").hasRole("ADMIN")
            .requestMatchers(HttpMethod.POST, "/api/session/activity").authenticated()
            .requestMatchers("/api/listings/**").authenticated()
            .anyRequest().denyAll())
        .exceptionHandling(errors -> errors
            .authenticationEntryPoint((request, response, failure) -> {
              response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
              response.setContentType(MediaType.APPLICATION_JSON_VALUE);
              json.writeValue(response.getOutputStream(), ApiError.of(request, "LOGIN_REQUIRED", "请先登录。"));
            })
            .accessDeniedHandler((request, response, failure) -> {
              response.setStatus(HttpServletResponse.SC_FORBIDDEN);
              response.setContentType(MediaType.APPLICATION_JSON_VALUE);
              var error = failure instanceof CsrfException
                  ? ApiError.of(request, "CSRF_INVALID", "页面凭据已更新，请重试。")
                  : ApiError.of(request, "ACCESS_DENIED", "当前账号无法访问此功能。");
              json.writeValue(response.getOutputStream(), error);
            }))
        .logout(logout -> logout.logoutUrl("/api/auth/logout")
            .logoutSuccessHandler((request, response, authentication) ->
                response.setStatus(HttpServletResponse.SC_NO_CONTENT)));
    return http.build();
  }
}

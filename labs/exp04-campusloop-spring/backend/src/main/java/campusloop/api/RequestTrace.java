package campusloop.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class RequestTrace extends OncePerRequestFilter {
  // 请求编号随日志和错误响应关联同一次请求，包括后续异常处理。
  static String id(HttpServletRequest request) {
    return (String) request.getAttribute(RequestTrace.class.getName());
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
      FilterChain chain) throws ServletException, IOException {
    String trace = UUID.randomUUID().toString();
    request.setAttribute(RequestTrace.class.getName(), trace);
    response.setHeader("X-Request-Id", trace);
    chain.doFilter(request, response);
  }
}

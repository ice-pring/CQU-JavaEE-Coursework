package cn.cqupulse.config;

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

/**
 * 最外层请求链路追踪与响应耗时观测过滤器（{@code HIGHEST_PRECEDENCE}，早于安全过滤链）。
 * 继承 {@link OncePerRequestFilter} 避免内部 Forward/Error 重复执行，负责透传/生成 {@code X-Request-Id} 并回写 {@code X-Response-Time-Ms}。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class RequestTraceFilter extends OncePerRequestFilter {
  public static final String ATTR_TRACE_ID = "cqupulse.traceId";
  public static final String ATTR_START_NS = "cqupulse.startNs";

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String incoming = request.getHeader("X-Request-Id");
    // 严格白名单校验透传值，防止 CRLF 响应头注入或日志伪造；不合法则生成 8 位短追踪码
    String traceId = (incoming != null && incoming.matches("[A-Za-z0-9_-]{6,36}"))
        ? incoming
        : UUID.randomUUID().toString().substring(0, 8);
    // 使用单调时钟 nanoTime 避免系统时钟回拨导致负数耗时
    long startNs = System.nanoTime();
    request.setAttribute(ATTR_TRACE_ID, traceId);
    request.setAttribute(ATTR_START_NS, startNs);
    response.setHeader("X-Request-Id", traceId);

    try {
      chain.doFilter(request, response);
    } finally {
      // 仅在响应头尚未提交时回写（兼容已刷出响应头的长连接 SSE）
      if (!response.isCommitted() && response.getHeader("X-Response-Time-Ms") == null) {
        long elapsedMs = Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
        response.setHeader("X-Response-Time-Ms", String.valueOf(elapsedMs));
      }
    }
  }
}

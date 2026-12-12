package cn.cqupulse.api;

import cn.cqupulse.config.RequestTraceFilter;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/**
 * 零缓冲响应耗时头注入切面（Spring MVC {@link ResponseBodyAdvice}）。
 * 在消息转换器刷出响应前读取 {@link RequestTraceFilter} 入口记录的纳秒起点并写入 {@code X-Response-Time-Ms}，
 * 避免使用响应包装缓冲导致 {@code /api/admin/crawl/events} 的 SSE 流式推送被整包阻塞。
 */
@RestControllerAdvice
public final class ResponseLatencyAdvice implements ResponseBodyAdvice<Object> {

  /** 覆盖全部经 {@link HttpMessageConverter} 写出的 REST、媒体与导出端点。 */
  @Override
  public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
    return true;
  }

  /** 在响应体写出前计算单调时钟耗时并注入 {@code X-Response-Time-Ms} 响应头。 */
  @Override
  public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType selectedContentType,
      Class<? extends HttpMessageConverter<?>> selectedConverterType,
      ServerHttpRequest request, ServerHttpResponse response) {
    if (request instanceof ServletServerHttpRequest servletReq) {
      // 读取 RequestTraceFilter 预置的单调时钟起点，Math.max 兜底防止时钟边界出现负数
      Object start = servletReq.getServletRequest().getAttribute(RequestTraceFilter.ATTR_START_NS);
      if (start instanceof Long startNs) {
        long elapsedMs = Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
        response.getHeaders().set("X-Response-Time-Ms", String.valueOf(elapsedMs));
      }
    }
    return body;
  }
}

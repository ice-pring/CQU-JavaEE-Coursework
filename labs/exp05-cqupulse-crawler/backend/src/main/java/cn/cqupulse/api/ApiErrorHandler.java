package cn.cqupulse.api;

import cn.cqupulse.config.RequestTraceFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 全局 REST 异常统一处理器（{@link RestControllerAdvice}）。
 * 将业务、校验、畸形请求与未预期异常归一化为 {@code {code, message, traceId}}（校验失败附加 {@code fields}），
 * 对未知服务端异常屏蔽堆栈与 SQL 细节，且 {@code traceId} 与 {@code X-Request-Id} 保持一致。
 */
@RestControllerAdvice
public final class ApiErrorHandler {

  /** 按业务异常携带的 HTTP 状态码与错误码原样输出。 */
  @ExceptionHandler(ApiException.class)
  ResponseEntity<Map<String, Object>> handleApi(ApiException ex) {
    return ResponseEntity.status(ex.status()).body(Map.of(
        "code", ex.code(),
        "message", ex.getMessage(),
        "traceId", traceId()));
  }

  /** 处理 {@code @Valid} 字段校验失败，返回 HTTP 400 与保序 {@code fields} 字段错误字典。 */
  @ExceptionHandler(MethodArgumentNotValidException.class)
  ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
    Map<String, String> fields = new LinkedHashMap<>();
    for (FieldError err : ex.getBindingResult().getFieldErrors()) {
      fields.put(err.getField(), err.getDefaultMessage());
    }
    return ResponseEntity.badRequest().body(Map.of(
        "code", "VALIDATION_FAILED",
        "message", "请求参数校验未通过，请检查输入项。",
        "fields", fields,
        "traceId", traceId()));
  }

  /** 处理领域或仓储层参数校验失败（如口令复杂度不达标、关键词长度越界），返回 HTTP 400。 */
  @ExceptionHandler(IllegalArgumentException.class)
  ResponseEntity<Map<String, Object>> handleBadArg(IllegalArgumentException ex) {
    return ResponseEntity.badRequest().body(Map.of(
        "code", "BAD_REQUEST",
        "message", ex.getMessage(),
        "traceId", traceId()));
  }

  /** 处理 JSON 语法错误、缺失请求体或路径/查询参数类型不匹配，返回 HTTP 400。 */
  @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
  ResponseEntity<Map<String, Object>> handleMalformed(Exception ex) {
    return ResponseEntity.badRequest().body(Map.of(
        "code", "INVALID_REQUEST",
        "message", "请求体格式或参数类型不合法，请检查后重试。",
        "traceId", traceId()));
  }

  /** 处理未匹配路由或静态资源的请求，返回 HTTP 404。 */
  @ExceptionHandler(NoResourceFoundException.class)
  ResponseEntity<Map<String, Object>> handleNotFound(NoResourceFoundException ex) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
        "code", "NOT_FOUND",
        "message", "请求的接口或资源不存在。",
        "traceId", traceId()));
  }

  /** 处理 HTTP 动词不匹配，返回 HTTP 405。 */
  @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
  ResponseEntity<Map<String, Object>> handleMethodNotAllowed(HttpRequestMethodNotSupportedException ex) {
    return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).body(Map.of(
        "code", "METHOD_NOT_ALLOWED",
        "message", "当前接口不支持 " + ex.getMethod() + " 请求方式。",
        "traceId", traceId()));
  }

  /**
   * 兜底拦截未预期系统异常，统一返回脱敏 HTTP 500，防止内部类名、连接串或 SQL 泄露给客户端。
   */
  @ExceptionHandler(Exception.class)
  ResponseEntity<Map<String, Object>> handleUnexpected(Exception ex) {
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of(
        "code", "INTERNAL_ERROR",
        "message", "服务处理请求时发生异常，请稍后重试。",
        "traceId", traceId()));
  }

  /**
   * 优先复用 {@link RequestTraceFilter} 绑定在请求上的链路追踪 ID 以与响应头 {@code X-Request-Id} 一致；
   * 无 Servlet 上下文（如单测）时降级生成 8 位短 UUID。
   */
  private static String traceId() {
    var attrs = RequestContextHolder.getRequestAttributes();
    if (attrs instanceof ServletRequestAttributes sra) {
      HttpServletRequest req = sra.getRequest();
      Object attr = req.getAttribute(RequestTraceFilter.ATTR_TRACE_ID);
      if (attr instanceof String s && !s.isBlank()) return s;
    }
    return UUID.randomUUID().toString().substring(0, 8);
  }
}

package campusloop.api;

import jakarta.servlet.http.HttpServletRequest;

record ApiError(String code, String message, String field, String traceId) {
  // 借用请求跟踪号连接用户看到的错误与服务端日志。
  static ApiError of(HttpServletRequest request, String code, String message) {
    return new ApiError(code, message, "", RequestTrace.id(request));
  }
}

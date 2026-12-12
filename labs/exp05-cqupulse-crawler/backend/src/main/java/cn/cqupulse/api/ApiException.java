package cn.cqupulse.api;

/**
 * 统一 REST 业务异常，携带精确 HTTP 状态码与机器可读错误码，
 * 由 {@link ApiErrorHandler#handleApi(ApiException)} 转为标准 {@code {code, message, traceId}} 载荷。
 */
public final class ApiException extends RuntimeException {
  private final int status;
  private final String code;

  public ApiException(int status, String code, String message) {
    super(message);
    this.status = status;
    this.code = code;
  }

  public int status() { return status; }

  public String code() { return code; }
}

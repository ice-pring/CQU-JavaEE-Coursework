package labgate.core;

/** 可安全展示给用户的业务错误；内部异常细节进入运行日志。 */
public class AppException extends RuntimeException {
  private static final long serialVersionUID = 1L;
  private final String code;
  private String reference = "";

  public AppException(String code, String message) {
    super(message);
    this.code = code;
  }

  public AppException(String code, String message, Throwable cause) {
    super(message, cause);
    this.code = code;
  }

  public String code() {
    return code;
  }

  public String reference() {
    return reference;
  }

  public AppException withReference(String value) {
    if (reference.isEmpty()) reference = value;
    return this;
  }
}

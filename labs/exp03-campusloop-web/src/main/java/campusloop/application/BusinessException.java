package campusloop.application;

// 可向使用者说明的业务失败；底层故障交给统一错误边界记录。
public class BusinessException extends RuntimeException {
  private static final long serialVersionUID = 1L;
  private final int status;
  private final String field;

  public BusinessException(int status, String message) {
    this(status, message, "");
  }

  public BusinessException(int status, String message, String field) {
    super(message);
    this.status = status;
    this.field = field;
  }

  public int getStatus() {
    return status;
  }

  // 表单可据此定位输入项；空值表示整次操作的失败。
  public String getField() {
    return field;
  }
}

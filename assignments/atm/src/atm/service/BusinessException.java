package atm.service;

/** 稳定错误码供自动测试判断，中文消息供界面显示。 */
public final class BusinessException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final String code;
    public BusinessException(String code, String message) { super(message); this.code = code; }
    public BusinessException(String code, String message, Throwable cause) { super(message, cause); this.code = code; }
    public String code() { return code; }
}

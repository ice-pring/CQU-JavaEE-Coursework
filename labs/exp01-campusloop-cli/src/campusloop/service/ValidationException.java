package campusloop.service;

/** 输入非法：空值、格式错误、超长、越界、价格不合法、口令强度不足等。 */
public final class ValidationException extends ServiceException {

    private static final long serialVersionUID = 1L;

    public ValidationException(String message) {
        super(message);
    }
}

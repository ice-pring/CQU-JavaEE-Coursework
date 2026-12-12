package campusloop.service;

/** 身份或权限不足：未登录、账号能力不符、非本人操作、账号被冻结。 */
public final class AuthorizationException extends ServiceException {

    private static final long serialVersionUID = 1L;

    public AuthorizationException(String message) {
        super(message);
    }
}

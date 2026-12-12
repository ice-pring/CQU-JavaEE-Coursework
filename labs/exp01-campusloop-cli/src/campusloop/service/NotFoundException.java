package campusloop.service;

/** 目标对象不存在或已被移除。 */
public final class NotFoundException extends ServiceException {

    private static final long serialVersionUID = 1L;

    public NotFoundException(String message) {
        super(message);
    }
}

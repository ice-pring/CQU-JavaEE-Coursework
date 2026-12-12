package campusloop.service;

/**
 * 服务层业务异常基类。
 *
 * <p>消息是给使用者看的中文短句，界面直接显示这条消息，不打印 Java 堆栈。
 * 子类区分「身份/权限」「找不到目标」「状态或规则不允许」「输入非法」四类，便于界面分类提示。
 */
public abstract class ServiceException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    protected ServiceException(String message) {
        super(message);
    }
}

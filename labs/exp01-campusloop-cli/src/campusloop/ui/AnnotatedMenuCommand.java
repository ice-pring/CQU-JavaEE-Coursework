package campusloop.ui;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Objects;

/** 具体命令：绑定注解扫描得到的方法与接收者，延迟到用户选择时执行。 */
final class AnnotatedMenuCommand implements MenuCommand {
    private final Object receiver;
    private final Method method;

    AnnotatedMenuCommand(Object receiver, Method method) {
        this.receiver = Objects.requireNonNull(receiver);
        this.method = Objects.requireNonNull(method);
    }

    @Override
    public boolean execute() {
        try {
            Object result = method.invoke(receiver);
            return !(result instanceof Boolean) || (Boolean) result;
        } catch (IllegalAccessException error) {
            throw new IllegalStateException("菜单方法无法访问：" + method.getName(), error);
        } catch (InvocationTargetException error) {
            Throwable cause = error.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException("菜单方法执行失败：" + method.getName(), cause);
        }
    }
}

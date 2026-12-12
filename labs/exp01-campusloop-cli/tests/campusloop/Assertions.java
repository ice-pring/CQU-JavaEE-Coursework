package campusloop.test;

import java.util.Objects;

/**
 * 自定义断言。
 *
 * <p>不使用默认关闭的 Java {@code assert}：断言失败直接抛 {@link AssertionError}，
 * 由 {@link TestRunner} 统计并以非 0 退出。所有断言都真实比较结果，不打印「测试通过」代替判断。
 */
public final class Assertions {

    private Assertions() {
    }

    public static void isTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    public static void isFalse(boolean condition, String message) {
        if (condition) {
            throw new AssertionError(message);
        }
    }

    public static void equals(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(message + "；期望=" + expected + " 实际=" + actual);
        }
    }

    public static void notEquals(Object unexpected, Object actual, String message) {
        if (Objects.equals(unexpected, actual)) {
            throw new AssertionError(message + "；不应等于 " + unexpected);
        }
    }

    /**
     * 断言某段代码抛出指定类型异常。
     *
     * @param expectedType 期望的异常类型（允许是其父类型）
     */
    public static void throwsException(Class<? extends Throwable> expectedType, Runnable action, String message) {
        Objects.requireNonNull(expectedType, "期望异常类型不能为空");
        try {
            action.run();
        } catch (Throwable error) {
            if (expectedType.isInstance(error)) {
                return;
            }
            throw new AssertionError(message + "；期望异常=" + expectedType.getSimpleName()
                    + " 实际异常=" + error.getClass().getSimpleName() + "：" + error.getMessage(), error);
        }
        throw new AssertionError(message + "；期望抛出 " + expectedType.getSimpleName() + " 但没有抛出任何异常");
    }
}

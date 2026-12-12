package campusloop.repository;

/**
 * 提交前的拦截点，用于在测试中注入「提交失败」。
 *
 * <p>这是为了让「联动提交失败时不出现部分变更」可以被真实验证：拦截器在写回状态之前执行，
 * 一旦抛出异常，{@link DataStore} 的当前状态引用根本不会被替换，因此商品、订单、事件与统计都保持原样。
 * 生产运行时使用 {@link #none()}。
 */
@FunctionalInterface
public interface CommitInterceptor {

    void beforeCommit();

    static CommitInterceptor none() {
        return () -> {
        };
    }
}

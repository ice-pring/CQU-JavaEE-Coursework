package campusloop.repository;

import campusloop.domain.AuditEvent;
import campusloop.domain.Credential;
import campusloop.domain.Listing;
import campusloop.domain.Order;
import campusloop.domain.Review;
import campusloop.domain.User;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 共享内存存储：所有服务共用同一份数据，避免每个服务各持一套重复数据。
 *
 * <p>提交模型：
 * <ol>
 *   <li>服务层调用 {@link #beginWorkCopy()} 拿到深拷贝的工作副本；</li>
 *   <li>在副本上完成校验与变更；</li>
 *   <li>调用 {@link #commit(WorkCopy)} —— 先经过可注入的 {@link CommitInterceptor}，
 *       通过后把状态引用整体换掉，因此不存在「写了一半」的中间态。</li>
 * </ol>
 *
 * <p>边界声明：这是单进程内的内存提交，**不是**数据库事务，也不提供并发控制与持久化保证。
 */
public final class DataStore {

    private volatile State state = State.empty();
    private volatile CommitInterceptor commitInterceptor = CommitInterceptor.none();
    private final CommitPublisher publisher = new CommitPublisher();

    /** 开始一次业务操作，拿到彼此隔离的工作副本。 */
    public WorkCopy beginWorkCopy() {
        return WorkCopy.of(state);
    }

    /**
     * 提交工作副本。拦截器抛异常时当前状态不会被替换，调用方的变更等于没有发生。
     */
    public void commit(WorkCopy work) {
        Objects.requireNonNull(work, "工作副本不能为空");
        commitInterceptor.beforeCommit();
        int previousCount = state.events().size();
        state = work.toState();
        // 审计与业务状态先一起提交，再发布新增事件；消息属于可重建的派生展示。
        publisher.publish(state.events().subList(Math.min(previousCount, state.events().size()), state.events().size()));
    }

    public AutoCloseable observeCommits(CommitObserver observer) {
        return publisher.subscribe(observer);
    }

    /** 可观测的派发故障计数，业务记录不会因观察者故障回滚。 */
    public long observerDeliveryFailures() { return publisher.deliveryFailures(); }

    /** 注入提交前置动作，测试用它模拟提交失败。 */
    public void setCommitInterceptor(CommitInterceptor interceptor) {
        this.commitInterceptor = Objects.requireNonNull(interceptor, "拦截器不能为空");
    }

    /** 恢复正常提交行为。 */
    public void clearCommitInterceptor() {
        this.commitInterceptor = CommitInterceptor.none();
    }

    // ------------------------------------------------------------------
    // 只读访问（独立实体副本；查询谓词与读取结果均不能修改已提交状态）
    // ------------------------------------------------------------------

    public Repository<User> users() {
        return state.users();
    }

    public Repository<Listing> listings() {
        return state.listings();
    }

    public Repository<Order> orders() {
        return state.orders();
    }

    public Repository<Review> reviews() {
        return state.reviews();
    }

    public List<AuditEvent> events() {
        return state.events();
    }

    public int eventCount() {
        return state.events().size();
    }

    public Optional<Credential> credentialOf(String userId) {
        return Optional.ofNullable(state.credentials().get(userId));
    }

    public int credentialCount() {
        return state.credentials().size();
    }
}

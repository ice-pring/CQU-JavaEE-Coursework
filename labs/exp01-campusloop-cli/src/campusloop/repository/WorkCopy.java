package campusloop.repository;

import campusloop.domain.AuditAction;
import campusloop.domain.AuditEvent;
import campusloop.domain.Credential;
import campusloop.domain.Identifiable;
import campusloop.domain.Listing;
import campusloop.domain.Order;
import campusloop.domain.Review;
import campusloop.domain.TargetType;
import campusloop.domain.User;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * 一次业务操作的工作副本。
 *
 * <p>服务层在副本上读、校验、修改；只有调用 {@link DataStore#commit(WorkCopy)} 才会把结果换回主存储。
 * 副本里的实体是**深拷贝**（见各实体的 {@code deepCopy()}），所以：
 * <ul>
 *   <li>校验中途失败时，主存储完全没有被触碰；</li>
 *   <li>提交失败（例如测试注入的异常）时，商品、订单、事件与统计都不会出现部分变更。</li>
 * </ul>
 *
 * <p>本对象是**一次性**的：提交之后不应继续使用。
 */
public final class WorkCopy {

    private final InMemoryRepository<User> users;
    private final InMemoryRepository<Listing> listings;
    private final InMemoryRepository<Order> orders;
    private final InMemoryRepository<Review> reviews;
    private final Map<String, Credential> credentials;
    private final List<AuditEvent> events;

    private long eventSequence;
    private long userSequence;
    private long listingSequence;
    private long orderSequence;
    private long reviewSequence;
    private boolean submitted;

    private WorkCopy(InMemoryRepository<User> users,
                     InMemoryRepository<Listing> listings,
                     InMemoryRepository<Order> orders,
                     InMemoryRepository<Review> reviews,
                     Map<String, Credential> credentials,
                     List<AuditEvent> events,
                     long eventSequence,
                     long userSequence,
                     long listingSequence,
                     long orderSequence,
                     long reviewSequence) {
        this.users = users;
        this.listings = listings;
        this.orders = orders;
        this.reviews = reviews;
        this.credentials = credentials;
        this.events = events;
        this.eventSequence = eventSequence;
        this.userSequence = userSequence;
        this.listingSequence = listingSequence;
        this.orderSequence = orderSequence;
        this.reviewSequence = reviewSequence;
    }

    /** 从当前状态深拷贝出工作副本（由 {@link DataStore#beginWorkCopy()} 调用）。 */
    static WorkCopy of(State state) {
        InMemoryRepository<User> userCopy = new InMemoryRepository<>();
        for (User user : state.users().findAll()) {
            userCopy.put(user.deepCopy());
        }
        InMemoryRepository<Listing> listingCopy = new InMemoryRepository<>();
        for (Listing listing : state.listings().findAll()) {
            listingCopy.put(listing.deepCopy());
        }
        InMemoryRepository<Order> orderCopy = new InMemoryRepository<>();
        for (Order order : state.orders().findAll()) {
            orderCopy.put(order.deepCopy());
        }
        InMemoryRepository<Review> reviewCopy = new InMemoryRepository<>();
        for (Review review : state.reviews().findAll()) {
            reviewCopy.put(review.deepCopy());
        }
        return new WorkCopy(userCopy, listingCopy, orderCopy, reviewCopy,
                new LinkedHashMap<>(state.credentials()),
                new ArrayList<>(state.events()),
                state.eventSequence(), state.userSequence(), state.listingSequence(),
                state.orderSequence(), state.reviewSequence());
    }

    /** 把实体再次深拷贝后提交；提交后的工作对象引用不能修改主状态，同一副本不能重复提交。 */
    State toState() {
        if (submitted) {
            throw new IllegalStateException("工作副本已经提交，不能重复提交；请开始新的业务操作");
        }
        State result = new State(
                copyOf(users, User::deepCopy), copyOf(listings, Listing::deepCopy),
                copyOf(orders, Order::deepCopy), copyOf(reviews, Review::deepCopy),
                Collections.unmodifiableMap(new LinkedHashMap<>(credentials)),
                List.copyOf(events),
                eventSequence, userSequence, listingSequence, orderSequence, reviewSequence);
        submitted = true;
        return result;
    }

    // ------------------------------------------------------------------
    // 读取
    // ------------------------------------------------------------------

    public Repository<User> users() {
        return users;
    }

    public Repository<Listing> listings() {
        return listings;
    }

    public Repository<Order> orders() {
        return orders;
    }

    public Repository<Review> reviews() {
        return reviews;
    }

    public Optional<User> user(String id) {
        return users.findById(id);
    }

    public Optional<Listing> listing(String id) {
        return listings.findById(id);
    }

    public Optional<Order> order(String id) {
        return orders.findById(id);
    }

    public Optional<Review> review(String id) {
        return reviews.findById(id);
    }

    public Optional<Credential> credential(String userId) {
        return Optional.ofNullable(credentials.get(userId));
    }

    public List<AuditEvent> events() {
        return List.copyOf(events);
    }

    public int eventCount() {
        return events.size();
    }

    // ------------------------------------------------------------------
    // 写入
    // ------------------------------------------------------------------

    public void saveUser(User user) {
        users.put(Objects.requireNonNull(user, "用户不能为空"));
    }

    public void saveListing(Listing listing) {
        listings.put(Objects.requireNonNull(listing, "商品不能为空"));
    }

    public void saveOrder(Order order) {
        orders.put(Objects.requireNonNull(order, "订单不能为空"));
    }

    public void saveReview(Review review) {
        reviews.put(Objects.requireNonNull(review, "评价不能为空"));
    }

    public void saveCredential(String userId, Credential credential) {
        credentials.put(Objects.requireNonNull(userId, "用户ID不能为空"),
                Objects.requireNonNull(credential, "口令资料不能为空"));
    }

    /**
     * 追加一条审计事件并自动分配序号。
     *
     * <p>事件只在提交成功后才会出现在主存储里，因此失败的请求不会留下成功事件。
     */
    public AuditEvent appendEvent(Instant time,
                                  String actorId,
                                  AuditAction action,
                                  TargetType targetType,
                                  String targetId,
                                  String listingId,
                                  String orderId,
                                  String fromState,
                                  String toState,
                                  String reason,
                                  int listingVersion) {
        long sequence = ++eventSequence;
        AuditEvent event = new AuditEvent(sequence, time, actorId, action, targetType, targetId,
                listingId, orderId, fromState, toState, reason, listingVersion);
        events.add(event);
        return event;
    }

    // ------------------------------------------------------------------
    // ID 生成（与状态一起提交，提交失败则序号一并回滚）
    // ------------------------------------------------------------------

    public String nextUserId() {
        // 启动时直接写入的管理员也占用 ID，不能被后来注册的校园用户覆盖。
        String candidate;
        do {
            candidate = "U" + pad(++userSequence);
        } while (users.existsById(candidate));
        return candidate;
    }

    public String nextListingId() {
        return "L" + pad(++listingSequence);
    }

    public String nextOrderId() {
        return "O" + pad(++orderSequence);
    }

    public String nextReviewId() {
        return "R" + pad(++reviewSequence);
    }

    private static String pad(long value) {
        return String.format("%03d", value);
    }

    private static <T extends Identifiable> InMemoryRepository<T> copyOf(InMemoryRepository<T> source,
                                                                      UnaryOperator<T> cloneEntity) {
        InMemoryRepository<T> copy = new InMemoryRepository<>();
        for (T entity : source.findAll()) {
            copy.put(cloneEntity.apply(entity));
        }
        return copy;
    }
}

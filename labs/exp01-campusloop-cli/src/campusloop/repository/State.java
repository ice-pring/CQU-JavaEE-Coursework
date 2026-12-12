package campusloop.repository;

import campusloop.domain.AuditEvent;
import campusloop.domain.Credential;
import campusloop.domain.Listing;
import campusloop.domain.Order;
import campusloop.domain.Review;
import campusloop.domain.User;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 某一时刻的完整内存状态（一个不可变引用块）。
 *
 * <p>{@link DataStore} 只持有一个 {@code State} 引用，所以「提交」是一次引用交换：
 * 要么全部生效，要么完全没生效，不存在写到一半的中间态。
 *
 * <p>本类不提供并发保证，也不等于数据库事务：它只是让单进程内的联动变更具备「一次生效」的语义。
 */
final class State {

    private final Repository<User> users;
    private final Repository<Listing> listings;
    private final Repository<Order> orders;
    private final Repository<Review> reviews;
    private final Map<String, Credential> credentials;
    private final List<AuditEvent> events;
    private final long eventSequence;
    private final long userSequence;
    private final long listingSequence;
    private final long orderSequence;
    private final long reviewSequence;

    State(InMemoryRepository<User> users,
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
        this.users = new DetachedRepository<>(users, User::deepCopy);
        this.listings = new DetachedRepository<>(listings, Listing::deepCopy);
        this.orders = new DetachedRepository<>(orders, Order::deepCopy);
        this.reviews = new DetachedRepository<>(reviews, Review::deepCopy);
        this.credentials = credentials;
        this.events = events;
        this.eventSequence = eventSequence;
        this.userSequence = userSequence;
        this.listingSequence = listingSequence;
        this.orderSequence = orderSequence;
        this.reviewSequence = reviewSequence;
    }

    static State empty() {
        return new State(
                new InMemoryRepository<>(),
                new InMemoryRepository<>(),
                new InMemoryRepository<>(),
                new InMemoryRepository<>(),
                Collections.emptyMap(),
                List.of(),
                0L, 0L, 0L, 0L, 0L);
    }

    Repository<User> users() {
        return users;
    }

    Repository<Listing> listings() {
        return listings;
    }

    Repository<Order> orders() {
        return orders;
    }

    Repository<Review> reviews() {
        return reviews;
    }

    Map<String, Credential> credentials() {
        return credentials;
    }

    List<AuditEvent> events() {
        return events;
    }

    long eventSequence() {
        return eventSequence;
    }

    long userSequence() {
        return userSequence;
    }

    long listingSequence() {
        return listingSequence;
    }

    long orderSequence() {
        return orderSequence;
    }

    long reviewSequence() {
        return reviewSequence;
    }
}

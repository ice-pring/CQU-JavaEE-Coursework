package campusloop.repository;

import campusloop.domain.AuditEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 单线程提交后的事件发布器；一个观察者失败不阻断其他观察者，也不倒置提交结果。 */
final class CommitPublisher {
    private final List<CommitObserver> observers = new ArrayList<>();
    private long deliveryFailures;

    AutoCloseable subscribe(CommitObserver observer) {
        Objects.requireNonNull(observer, "观察者不能为空");
        observers.add(observer);
        return () -> observers.remove(observer);
    }

    void publish(List<AuditEvent> events) {
        if (events.isEmpty()) { return; }
        List<AuditEvent> immutable = List.copyOf(events);
        for (CommitObserver observer : List.copyOf(observers)) {
            try {
                observer.onCommitted(immutable);
            } catch (RuntimeException error) {
                deliveryFailures++;
            }
        }
    }

    long deliveryFailures() { return deliveryFailures; }
}

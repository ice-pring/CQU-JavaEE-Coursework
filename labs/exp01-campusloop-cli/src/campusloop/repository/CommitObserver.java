package campusloop.repository;

import campusloop.domain.AuditEvent;
import java.util.List;

/** 观察者仅接收已经提交的不可变事件；不能参与关键业务提交的成败判定。 */
@FunctionalInterface
public interface CommitObserver {
    void onCommitted(List<AuditEvent> events);
}

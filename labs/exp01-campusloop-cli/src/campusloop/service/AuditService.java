package campusloop.service;

import campusloop.domain.AuditEvent;
import campusloop.domain.Capability;
import campusloop.domain.Order;
import campusloop.domain.User;
import campusloop.repository.DataStore;

import java.time.Clock;
import java.util.Comparator;
import java.util.List;

/**
 * 审计与时间线服务（记录由各业务服务在提交时写入，这里只负责按权限查询）。
 *
 * <p>记录以追加方式保存在本次运行的内存中，不提供持久化、防篡改或司法证据能力。
 */
public final class AuditService extends BaseService {

    AuditService(DataStore store, Clock clock) {
        super(store, clock);
    }

    /** 订单时间线：权限跟随订单，只允许本订单的买家、卖家或管理员查看。 */
    public List<AuditEvent> eventsForOrder(AuthenticatedSession session, String orderId) {
        User actor = requireActor(session);
        Order order = readOrder(orderId);
        if (!actor.hasCapability(Capability.ADMIN)
                && !actor.id().equals(order.buyerId())
                && !actor.id().equals(order.sellerId())) {
            throw new AuthorizationException("只能查看自己参与的订单记录");
        }
        return store.events().stream()
                .filter(event -> orderId.equals(event.orderId()))
                .sorted(Comparator.comparingLong(AuditEvent::sequence))
                .toList();
    }

    /** 全部记录，仅管理员。 */
    public List<AuditEvent> allEvents(AuthenticatedSession session) {
        requireAdmin(session, "查看全部业务记录");
        return store.events().stream()
                .sorted(Comparator.comparingLong(AuditEvent::sequence))
                .toList();
    }

    /** 当前运行期内的事件总数（统计用）。 */
    public int eventCount() {
        return store.eventCount();
    }
}

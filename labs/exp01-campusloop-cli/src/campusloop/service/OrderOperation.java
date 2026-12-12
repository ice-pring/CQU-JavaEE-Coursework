package campusloop.service;

import campusloop.domain.AuditAction;
import campusloop.domain.Order;
import campusloop.domain.User;
import campusloop.repository.DataStore;
import campusloop.repository.WorkCopy;
import campusloop.service.dto.OrderView;

import java.time.Clock;
import java.time.Instant;

/** 模板方法：固定工作副本、鉴权、校验、变更、审计、提交的顺序。 */
abstract class OrderOperation extends BaseService {
    OrderOperation(DataStore store, Clock clock) { super(store, clock); }

    /** 子类不能绕开提交顺序；任何前置步骤失败都不会触碰主存储。 */
    final OrderView execute(AuthenticatedSession session, String orderId) {
        WorkCopy work = store.beginWorkCopy();
        User actor = requireActor(work, session);
        Order order = requireOrder(work, orderId);
        Context context = new Context(work, actor, order, now());
        authorize(context);
        validate(context);
        String before = order.status().label();
        applyRule(() -> mutate(context));
        work.saveOrder(order);
        recordOrderEvent(work, actor.id(), action(), order, before, order.status().label(), description());
        commit(work);
        return OrderView.of(order, displayNameOf(order.buyerId()), displayNameOf(order.sellerId()));
    }

    protected abstract void authorize(Context context);
    protected void validate(Context context) { }
    protected abstract void mutate(Context context);
    protected abstract AuditAction action();
    protected abstract String description();

    protected record Context(WorkCopy work, User actor, Order order, Instant time) { }
}

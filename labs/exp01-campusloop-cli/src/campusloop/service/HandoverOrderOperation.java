package campusloop.service;

import campusloop.domain.AuditAction;
import campusloop.repository.DataStore;
import java.time.Clock;

/** 交付操作的差异由钩子表达，共用模板的鉴权和原子提交骨架。 */
final class HandoverOrderOperation extends OrderOperation {
    HandoverOrderOperation(DataStore store, Clock clock) { super(store, clock); }
    @Override protected void authorize(Context c) {
        requireSameUser(c.order().sellerId(), c.actor().id(), "只有本订单的卖家可以标记交付");
    }
    @Override protected void mutate(Context c) { c.order().markHandover(c.time()); }
    @Override protected AuditAction action() { return AuditAction.MARK_HANDOVER; }
    @Override protected String description() { return "卖家标记已交付，等待买家确认"; }
}

package campusloop.service;

import campusloop.domain.AuditAction;
import campusloop.repository.DataStore;
import java.time.Clock;

/** 接单只改变订单；使用模板开始时的同一个业务时间判断截止点。 */
final class AcceptOrderOperation extends OrderOperation {
    AcceptOrderOperation(DataStore store, Clock clock) { super(store, clock); }
    @Override protected void authorize(Context c) {
        requireSameUser(c.order().sellerId(), c.actor().id(), "只有本订单的卖家可以接单");
    }
    @Override protected void validate(Context c) {
        if (c.order().isExpiredAt(c.time())) {
            throw new BusinessRuleException("该预约已到截止时间，不能接单；请返回菜单执行超时释放");
        }
    }
    @Override protected void mutate(Context c) { c.order().accept(c.time()); }
    @Override protected AuditAction action() { return AuditAction.ACCEPT_ORDER; }
    @Override protected String description() { return "卖家接单，等待线下交付"; }
}

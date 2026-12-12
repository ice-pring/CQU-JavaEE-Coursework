package campusloop.service;

import campusloop.domain.AuditAction;
import campusloop.domain.AuditEvent;
import campusloop.domain.Order;
import campusloop.domain.TargetType;
import campusloop.repository.CommitObserver;
import campusloop.repository.DataStore;
import campusloop.service.dto.MessageView;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 具体观察者：由已提交的交易事件投影站内消息；按事件与接收者幂等去重。 */
final class MessageProjector implements CommitObserver {
    private final DataStore store;
    private final Map<String, MessageView> messages = new LinkedHashMap<>();

    MessageProjector(DataStore store) { this.store = store; }

    @Override public void onCommitted(List<AuditEvent> events) {
        for (AuditEvent event : events) {
            if (event.targetType() != TargetType.ORDER || event.orderId() == null) { continue; }
            store.orders().findById(event.orderId()).ifPresent(order -> project(event, order));
        }
    }

    private void project(AuditEvent event, Order order) {
        if (event.action() == AuditAction.EXPIRED_ORDER) {
            deliver(event, order, order.buyerId());
            deliver(event, order, order.sellerId());
        } else {
            String recipient = event.actorId().equals(order.buyerId()) ? order.sellerId() : order.buyerId();
            deliver(event, order, recipient);
        }
    }

    private void deliver(AuditEvent event, Order order, String recipient) {
        String id = "M" + event.sequence() + "-" + recipient;
        messages.putIfAbsent(id, new MessageView(id, event.sequence(), recipient, order.id(),
                titleFor(event.action()) + " · " + order.snapshot().title(),
                event.reason() == null ? "" : event.reason(), event.time(), false));
    }

    private static String titleFor(AuditAction action) {
        return switch (action) {
            case CREATE_ORDER -> "收到新预约";
            case ACCEPT_ORDER -> "卖家已接单";
            case MARK_HANDOVER -> "卖家已标记交付";
            case CONFIRM_RECEIPT -> "买家已确认完成";
            case CANCEL_ORDER -> "订单已取消";
            case REJECT_ORDER -> "预约未被接受";
            case EXPIRED_ORDER -> "预约已超时释放";
            default -> action.label();
        };
    }

    /** 补投重放不会重复生成消息，也不会把已读消息变回未读。 */
    void synchronize() { onCommitted(store.events()); }
    List<MessageView> all() { synchronize(); return List.copyOf(messages.values()); }
    MessageView find(String id) { synchronize(); return messages.get(id); }
    void markRead(String id) { messages.computeIfPresent(id, (key, value) -> value.asRead()); }
}

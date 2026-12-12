package campusloop.service;

import campusloop.domain.User;
import campusloop.repository.DataStore;
import campusloop.service.dto.MessageView;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;

/** 消息中心仅访问本人的派生消息；已读状态不会修改交易、审计或平台统计。 */
public final class MessageService extends BaseService {
    private final MessageProjector projector;

    MessageService(DataStore store, Clock clock) {
        super(store, clock);
        projector = new MessageProjector(store);
        store.observeCommits(projector);
    }

    public List<MessageView> myMessages(AuthenticatedSession session) {
        User actor = requireActor(session);
        return projector.all().stream().filter(message -> message.recipientId().equals(actor.id()))
                .sorted(Comparator.comparingLong(MessageView::eventSequence).reversed()).toList();
    }

    public long unreadCount(AuthenticatedSession session) {
        return myMessages(session).stream().filter(message -> !message.read()).count();
    }

    public void markRead(AuthenticatedSession session, String messageId) {
        User actor = requireActor(session);
        MessageView message = projector.find(messageId);
        if (message == null) { throw new NotFoundException("消息不存在"); }
        requireSameUser(message.recipientId(), actor.id(), "只能阅读自己的站内消息");
        projector.markRead(messageId);
    }

    public void markAllRead(AuthenticatedSession session) {
        myMessages(session).forEach(message -> projector.markRead(message.id()));
    }
}

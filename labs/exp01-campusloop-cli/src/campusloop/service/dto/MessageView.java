package campusloop.service.dto;

import java.time.Instant;

/** 站内消息的不可变视图，消息编号由事件序号和接收者共同确定。 */
public record MessageView(String id, long eventSequence, String recipientId, String orderId,
                          String title, String detail, Instant time, boolean read) {
    public String timeText() { return TimeText.format(time); }
    public MessageView asRead() {
        return new MessageView(id, eventSequence, recipientId, orderId, title, detail, time, true);
    }
}

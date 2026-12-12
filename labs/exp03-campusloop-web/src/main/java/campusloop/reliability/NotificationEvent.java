package campusloop.reliability;

import java.time.LocalDateTime;
import java.util.List;

// 提交时固定的通知内容与收件人；重放继续使用原事件身份。
public record NotificationEvent(
    long id,
    String kind,
    String sourceKind,
    long sourceId,
    long sourceEventId,
    String title,
    String body,
    LocalDateTime createdAt,
    List<Long> recipients) {
  public NotificationEvent {
    recipients = List.copyOf(recipients);
  }
}

package campusloop.reliability;

import campusloop.persistence.Sql;
import java.sql.Connection;
import java.sql.SQLException;

// 重放补齐缺失收件记录；已有消息的内容和已读状态继续保留。
public final class InboxProjection implements EventObserver {
  @Override
  public String code() {
    return "inbox-v1";
  }

  @Override
  // 把事件转成收件人的站内消息，同一来源与收件人重复处理时不会新增副本。
  public void project(Connection c, NotificationEvent event) throws SQLException {
    for (long user : event.recipients())
      Sql.update(
          c,
          "INSERT INTO user_message(user_id,order_id,listing_id,event_id,title,body,created_at)"
              + " SELECT ?,?,?,?,?,?,? WHERE NOT EXISTS(SELECT 1 FROM user_message WHERE event_id=?"
              + " AND user_id=?)",
          user,
          "ORDER".equals(event.sourceKind()) ? event.sourceId() : null,
          "LISTING".equals(event.sourceKind()) ? event.sourceId() : null,
          event.id(),
          event.title(),
          event.body(),
          event.createdAt(),
          event.id(),
          user);
  }
}

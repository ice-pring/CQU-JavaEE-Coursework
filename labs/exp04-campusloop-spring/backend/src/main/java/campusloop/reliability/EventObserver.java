package campusloop.reliability;

import java.sql.Connection;
import java.sql.SQLException;

// 每个观察者在独立投影事务中处理事件，并用稳定编码保存处理进度。
public interface EventObserver {
  String code();

  void project(Connection connection, NotificationEvent event) throws SQLException;
}

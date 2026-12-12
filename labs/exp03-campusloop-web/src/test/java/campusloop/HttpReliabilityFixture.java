package campusloop;

import campusloop.application.OrderService;
import campusloop.persistence.Database;
import campusloop.persistence.SeedData;
import campusloop.persistence.Sql;
import campusloop.reliability.EventObserver;
import campusloop.reliability.NotificationEvent;
import campusloop.reliability.NotificationEvents;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

// 仅供隔离HTTP验收：在容器启动前准备已到期订单及等待人工重放的持久化事件。
public final class HttpReliabilityFixture {
  private HttpReliabilityFixture() {}

  public static void main(String[] arguments) throws Exception {
    Path directory = Path.of(arguments[0]).toAbsolutePath();
    Files.createDirectories(directory);
    Clock now = Clock.systemDefaultZone();
    Clock earlier = Clock.offset(now, Duration.ofMinutes(-31));
    long order;
    try (var database = new Database(directory.resolve("campusloop"))) {
      SeedData.initialize(database, earlier, true);
      var events =
          new NotificationEvents(
              database,
              earlier,
              List.of(
                  new EventObserver() {
                    public String code() {
                      return "inbox-v1";
                    }

                    public void project(Connection c, NotificationEvent event) throws SQLException {
                      throw new SQLException("HTTP验收中模拟投影故障", "23513");
                    }
                  }));
      order =
          new OrderService(database, earlier, events).create(1, 1, 1, UUID.randomUUID().toString());
      database.transaction(
          c -> {
            Sql.update(
                c,
                "UPDATE notification_delivery SET next_attempt_at=? WHERE delivered_at IS NULL",
                LocalDateTime.now(now).plusHours(1));
            return null;
          });
    }
    Files.writeString(directory.resolve("http-fixture.json"), "{\"order\":" + order + "}");
  }
}

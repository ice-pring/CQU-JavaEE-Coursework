package campusloop.reliability;

import campusloop.application.BusinessException;
import campusloop.authorization.AccessControl;
import campusloop.authorization.AccessSubject;
import campusloop.authorization.AccessTarget;
import campusloop.authorization.AuditStore;
import campusloop.authorization.Permission;
import campusloop.persistence.Database;
import campusloop.persistence.Sql;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// 事务发件箱与可重入投影：业务提交后尝试送达，积压由维护器继续处理。
public final class NotificationEvents {
  public record Batch(int attempted, int delivered, int failed) {}

  private record Delivery(long event, String observer) {}

  private final Database database;
  private final Clock clock;
  private final Map<String, EventObserver> observers;

  public NotificationEvents(Database database, Clock clock) {
    this(database, clock, List.of(new InboxProjection()));
  }

  public NotificationEvents(Database database, Clock clock, List<EventObserver> registrations) {
    this.database = database;
    this.clock = clock;
    Map<String, EventObserver> configured = new LinkedHashMap<>();
    for (EventObserver observer : registrations) {
      if (!observer.code().matches("[a-z][a-z0-9-]{1,39}")
          || configured.putIfAbsent(observer.code(), observer) != null)
        throw new IllegalArgumentException("观察者编码须唯一且使用2—40位小写字母、数字或连字符");
    }
    if (configured.isEmpty()) throw new IllegalArgumentException("至少需要一个事件观察者");
    observers = Map.copyOf(configured);
  }

  // 在调用者的业务事务中记录通知事件、收件人及观察者进度，保证通知意图随业务一起持久化。
  public long append(
      Connection c,
      String kind,
      String source,
      long sourceId,
      long sourceEvent,
      String title,
      String body,
      LocalDateTime created,
      long... recipients)
      throws SQLException {
    if (!List.of("ORDER", "LISTING").contains(source) || recipients.length == 0)
      throw new IllegalArgumentException("通知须绑定订单或商品，并指定收件人");
    long id =
        Sql.insert(
            c,
            "INSERT INTO"
                + " notification_event(event_kind,source_kind,source_id,source_event_id,title,body,created_at)"
                + " VALUES(?,?,?,?,?,?,?)",
            kind,
            source,
            sourceId,
            sourceEvent,
            title,
            body,
            created);
    for (long user : Arrays.stream(recipients).distinct().toArray())
      Sql.update(c, "INSERT INTO notification_recipient VALUES(?,?)", id, user);
    // 数据库按微秒保存时间。首投以向下取整的时间登记，避免舍入后尚未到期。
    var readyAt = created.truncatedTo(ChronoUnit.MICROS);
    for (String observer : observers.keySet())
      Sql.update(
          c,
          "INSERT INTO notification_delivery(event_id,observer_code,next_attempt_at) VALUES(?,?,?)",
          id,
          observer,
          readyAt);
    return id;
  }

  // 提交后的快速投影控制工作量；发送失败保留发件箱，由后台重试。
  // 业务提交完成后提示调度器尽快派生站内通知，周期任务也会处理待投影记录。
  public void deliverSoon() {
    try {
      dispatchDue(16);
    } catch (RuntimeException unavailable) {
      System.getLogger(getClass().getName())
          .log(System.Logger.Level.WARNING, "业务已提交，通知将在运行维护中继续派生", unavailable);
    }
  }

  public Batch dispatchDue(int limit) {
    if (limit < 1 || limit > 100) throw new IllegalArgumentException("每批投影处理1—100项");
    List<Delivery> pending =
        database.read(
            c -> {
              List<Delivery> result = new ArrayList<>();
              String codes = String.join(",", java.util.Collections.nCopies(observers.size(), "?"));
              List<Object> values = new ArrayList<>(observers.keySet());
              values.add(LocalDateTime.now(clock));
              values.add(limit);
              try (var statement =
                      Sql.prepare(
                          c,
                          "SELECT event_id,observer_code FROM notification_delivery WHERE"
                              + " delivered_at IS NULL AND observer_code IN ("
                              + codes
                              + ") AND next_attempt_at<=? ORDER BY"
                              + " next_attempt_at,event_id,observer_code LIMIT ?",
                          values.toArray());
                  var rows = statement.executeQuery()) {
                while (rows.next()) result.add(new Delivery(rows.getLong(1), rows.getString(2)));
              }
              return List.copyOf(result);
            });
    int delivered = 0, failed = 0;
    for (Delivery delivery : pending) {
      try {
        if (database.transaction(c -> deliver(c, delivery))) delivered++;
      } catch (RuntimeException error) {
        // 若提交结果未知，先以持久化投影标记为准；已送达的记录继续保持成功状态。
        if (recordFailure(delivery, error)) failed++;
      }
    }
    return new Batch(pending.size(), delivered, failed);
  }

  // 锁定单项投影进度，观察者写入与送达标记同事务完成；重复调度沿用已送达结果。
  private boolean deliver(Connection c, Delivery delivery) throws SQLException {
    try (var statement =
            Sql.prepare(
                c,
                "SELECT delivered_at,next_attempt_at FROM notification_delivery WHERE event_id=?"
                    + " AND observer_code=? FOR UPDATE",
                delivery.event(),
                delivery.observer());
        var rows = statement.executeQuery()) {
      if (!rows.next() || rows.getObject(1) != null) return false;
      if (LocalDateTime.now(clock).isBefore(rows.getObject(2, LocalDateTime.class))) return false;
    }
    NotificationEvent event = load(c, delivery.event());
    observers.get(delivery.observer()).project(c, event);
    Sql.update(
        c,
        "UPDATE notification_delivery SET delivered_at=?,attempts=attempts+1,last_error='' WHERE"
            + " event_id=? AND observer_code=?",
        LocalDateTime.now(clock),
        delivery.event(),
        delivery.observer());
    return true;
  }

  // 先复查持久化送达标记，再登记退避重试；提交结果未知时以已提交事实为准。
  private boolean recordFailure(Delivery delivery, RuntimeException error) {
    Throwable cause = error.getCause() == null ? error : error.getCause();
    String reason =
        cause instanceof SQLException sql
            ? "通知派生暂未完成，数据库返回状态" + sql.getSQLState() + "。处理后可重新派生。"
            : cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    String finalReason = reason.substring(0, Math.min(500, reason.length()));
    try {
      return database.transaction(
          c -> {
            int attempts;
            try (var statement =
                    Sql.prepare(
                        c,
                        "SELECT attempts,delivered_at FROM notification_delivery WHERE event_id=?"
                            + " AND observer_code=? FOR UPDATE",
                        delivery.event(),
                        delivery.observer());
                var rows = statement.executeQuery()) {
              if (!rows.next() || rows.getObject(2) != null) return false;
              attempts = rows.getInt(1);
            }
            long delay = 1L << Math.min(attempts + 1, 8);
            Sql.update(
                c,
                "UPDATE notification_delivery SET"
                    + " attempts=attempts+1,next_attempt_at=?,last_error=? WHERE event_id=? AND"
                    + " observer_code=?",
                LocalDateTime.now(clock).plusSeconds(delay),
                finalReason,
                delivery.event(),
                delivery.observer());
            return true;
          });
    } catch (RuntimeException recordingFailure) {
      recordingFailure.addSuppressed(error);
      throw recordingFailure;
    }
  }

  public void replay(AccessSubject subject, long event) {
    database.transaction(
        c -> {
          var decision =
              AccessControl.require(c, subject, Permission.SYSTEM_OPERATE, AccessTarget.system());
          load(c, event);
          Sql.update(
              c,
              "UPDATE notification_delivery SET delivered_at=NULL,next_attempt_at=? WHERE"
                  + " event_id=?",
              LocalDateTime.now(clock),
              event);
          AuditStore.write(
              c,
              subject,
              "notification:replay",
              AccessTarget.system(),
              "SUCCESS",
              decision.revision(),
              "通知事件 #" + event + "已进入重放队列",
              "沿用原事件、原收件人和原内容；已有消息与已读状态保留。",
              clock);
          return null;
        });
    deliverSoon();
  }

  // 观察者按事件编号读取统一的通知源，重试时仍使用相同事件信息。
  public static NotificationEvent load(Connection c, long id) throws SQLException {
    List<Long> recipients = new ArrayList<>();
    try (var statement =
            Sql.prepare(
                c,
                "SELECT user_id FROM notification_recipient WHERE event_id=? ORDER BY user_id",
                id);
        var rows = statement.executeQuery()) {
      while (rows.next()) recipients.add(rows.getLong(1));
    }
    try (var statement = Sql.prepare(c, "SELECT * FROM notification_event WHERE id=?", id);
        var rows = statement.executeQuery()) {
      if (!rows.next()) throw new BusinessException(404, "这条通知事件暂时找不到了。");
      return new NotificationEvent(
          id,
          rows.getString("event_kind"),
          rows.getString("source_kind"),
          rows.getLong("source_id"),
          rows.getLong("source_event_id"),
          rows.getString("title"),
          rows.getString("body"),
          rows.getObject("created_at", LocalDateTime.class),
          recipients);
    }
  }
}

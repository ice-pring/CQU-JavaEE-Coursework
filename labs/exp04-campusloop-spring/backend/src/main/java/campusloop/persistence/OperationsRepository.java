package campusloop.persistence;

import campusloop.application.BusinessException;
import campusloop.authorization.AccessControl;
import campusloop.authorization.AccessSubject;
import campusloop.authorization.AccessTarget;
import campusloop.authorization.Permission;
import campusloop.reliability.RuntimeMaintenance;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

// 运行中心展示持久化队列和最近检查；操作入口继续使用动态系统权限。
public final class OperationsRepository {
  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss");
  private final Database database;
  private final Clock clock;
  private final RuntimeMaintenance runtime;

  public OperationsRepository(Database database, Clock clock, RuntimeMaintenance runtime) {
    this.database = database;
    this.clock = clock;
    this.runtime = runtime;
  }

  // 运营视图整合维护周期、消息投影和一致性检查结果，避免跨入口查找。
  public Map<String, Object> overview(AccessSubject subject, String filter, int page, Long run) {
    if (!Set.of("all", "pending", "retry", "delivered").contains(filter))
      throw new BusinessException(400, "请选择有效的投影状态。");
    MemberRepository.page(page);
    return database.snapshot(
        c -> {
          AccessControl.require(c, subject, Permission.SYSTEM_READ, AccessTarget.system());
          LocalDateTime now = LocalDateTime.now(clock);
          Map<String, Object> view = new LinkedHashMap<>();
          view.put(
              "pending",
              scalar(c, "SELECT COUNT(*) FROM notification_delivery WHERE delivered_at IS NULL"));
          view.put(
              "retry",
              scalar(
                  c,
                  "SELECT COUNT(*) FROM notification_delivery WHERE delivered_at IS NULL AND"
                      + " attempts>0"));
          view.put(
              "delivered",
              scalar(
                  c, "SELECT COUNT(*) FROM notification_delivery WHERE delivered_at IS NOT NULL"));
          view.put(
              "overdue",
              scalar(
                  c,
                  "SELECT COUNT(*) FROM trade_order WHERE status='REQUESTED' AND"
                      + " COALESCE(accept_deadline,DATEADD('MINUTE',30,created_at))<=?",
                  now));
          view.put("closed", scalar(c, "SELECT COUNT(*) FROM trade_order WHERE status='EXPIRED'"));
          view.put("running", runtime.isRunning());
          var pulse = runtime.latest();
          if (pulse != null)
            view.put(
                "pulse",
                Map.of(
                    "time",
                    pulse.time().format(TIME),
                    "expired",
                    pulse.expired(),
                    "delivered",
                    pulse.delivered(),
                    "failures",
                    pulse.failures(),
                    "error",
                    pulse.error()));
          String where =
              switch (filter) {
                case "pending" -> " WHERE d.delivered_at IS NULL AND d.attempts=0";
                case "retry" -> " WHERE d.delivered_at IS NULL AND d.attempts>0";
                case "delivered" -> " WHERE d.delivered_at IS NOT NULL";
                default -> " WHERE TRUE";
              };
          long total = scalar(c, "SELECT COUNT(*) FROM notification_delivery d" + where);
          int pages = (int) Math.max(1, (total + 19) / 20), current = Math.min(page, pages);
          List<Map<String, Object>> deliveries = new ArrayList<>();
          try (var statement =
                  Sql.prepare(
                      c,
                      "SELECT"
                          + " e.*,d.observer_code,d.delivered_at,d.attempts,d.next_attempt_at,d.last_error,(SELECT"
                          + " COUNT(*) FROM notification_recipient r WHERE r.event_id=e.id)"
                          + " recipients FROM notification_event e JOIN notification_delivery d ON"
                          + " d.event_id=e.id"
                          + where
                          + " ORDER BY e.id DESC,d.observer_code LIMIT 20 OFFSET ?",
                      (current - 1) * 20);
              var rows = statement.executeQuery()) {
            while (rows.next()) {
              Map<String, Object> row = new LinkedHashMap<>();
              row.put("id", rows.getLong("id"));
              row.put("kind", rows.getString("event_kind"));
              row.put("title", rows.getString("title"));
              row.put("body", rows.getString("body"));
              row.put(
                  "source",
                  ("ORDER".equals(rows.getString("source_kind")) ? "订单" : "商品")
                      + " #"
                      + rows.getLong("source_id"));
              row.put("observer", rows.getString("observer_code"));
              row.put("recipients", rows.getLong("recipients"));
              row.put("attempts", rows.getInt("attempts"));
              var delivered = rows.getObject("delivered_at", LocalDateTime.class);
              row.put(
                  "state",
                  delivered != null
                      ? "delivered"
                      : rows.getInt("attempts") > 0 ? "retry" : "pending");
              row.put(
                  "time",
                  (delivered == null
                          ? rows.getObject("next_attempt_at", LocalDateTime.class)
                          : delivered)
                      .format(TIME));
              row.put("error", rows.getString("last_error"));
              deliveries.add(row);
            }
          }
          view.put("deliveries", deliveries);
          view.put("total", total);
          view.put("page", current);
          view.put("pages", pages);
          List<Map<String, Object>> history = new ArrayList<>();
          try (var statement =
                  Sql.prepare(
                      c,
                      "SELECT r.*,u.display_name FROM consistency_run r JOIN app_user u ON"
                          + " u.id=r.actor_id ORDER BY r.id DESC LIMIT 20");
              var rows = statement.executeQuery()) {
            while (rows.next())
              history.add(
                  Map.of(
                      "id",
                      rows.getLong("id"),
                      "time",
                      rows.getObject("created_at", LocalDateTime.class).format(TIME),
                      "actor",
                      rows.getString("display_name"),
                      "errors",
                      rows.getInt("error_checks"),
                      "warnings",
                      rows.getInt("warning_checks"),
                      "total",
                      rows.getInt("total_checks")));
          }
          view.put("history", history);
          Long selected =
              run == null ? history.isEmpty() ? null : (Long) history.get(0).get("id") : run;
          if (selected != null) {
            Map<String, Object> selectedRun = new LinkedHashMap<>();
            try (var statement =
                    Sql.prepare(
                        c,
                        "SELECT r.*,u.display_name FROM consistency_run r JOIN app_user u ON"
                            + " u.id=r.actor_id WHERE r.id=?",
                        selected);
                var rows = statement.executeQuery()) {
              if (!rows.next()) throw new BusinessException(404, "这份检查记录暂时找不到了。");
              selectedRun.put("id", selected);
              selectedRun.put(
                  "time", rows.getObject("created_at", LocalDateTime.class).format(TIME));
              selectedRun.put("actor", rows.getString("display_name"));
              selectedRun.put("total", rows.getInt("total_checks"));
              selectedRun.put("errors", rows.getInt("error_checks"));
              selectedRun.put("warnings", rows.getInt("warning_checks"));
            }
            Map<String, List<Map<String, Object>>> groups = new LinkedHashMap<>();
            try (var statement =
                    Sql.prepare(
                        c,
                        "SELECT * FROM consistency_result WHERE run_id=? ORDER BY CASE group_label"
                            + " WHEN '交易资源' THEN 0 WHEN '内容与账号' THEN 1 ELSE 2 END,check_code",
                        selected);
                var rows = statement.executeQuery()) {
              while (rows.next())
                groups
                    .computeIfAbsent(rows.getString("group_label"), key -> new ArrayList<>())
                    .add(
                        Map.of(
                            "code",
                            rows.getString("check_code"),
                            "label",
                            rows.getString("label"),
                            "severity",
                            rows.getString("severity"),
                            "affected",
                            rows.getLong("affected"),
                            "explanation",
                            rows.getString("explanation"),
                            "samples",
                            rows.getString("samples")));
            }
            selectedRun.put(
                "groups",
                groups.entrySet().stream()
                    .map(group -> Map.of("label", group.getKey(), "findings", group.getValue()))
                    .toList());
            view.put("check", selectedRun);
          }
          return view;
        });
  }

  private static long scalar(Connection c, String query, Object... values) throws SQLException {
    try (var statement = Sql.prepare(c, query, values);
        var rows = statement.executeQuery()) {
      rows.next();
      return rows.getLong(1);
    }
  }
}

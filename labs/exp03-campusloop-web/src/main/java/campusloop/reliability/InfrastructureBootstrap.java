package campusloop.reliability;

import campusloop.persistence.Database;
import campusloop.persistence.Sql;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;

// 每项能力独立迁移一次，之后保留管理员的撤权决定。
public final class InfrastructureBootstrap {
  private InfrastructureBootstrap() {}

  public static void initialize(Database database, Clock clock) {
    database.governance(
        c -> {
          gallery(c, clock);
          grants(
              c,
              "m3-conversations",
              new String[][] {{"MEMBER", "chat:read", "OWN"}, {"MEMBER", "chat:send", "OWN"}},
              clock);
          Sql.update(
              c,
              "UPDATE trade_order SET accept_deadline=DATEADD('MINUTE',30,created_at) WHERE"
                  + " accept_deadline IS NULL");
          grants(
              c,
              "m3-reliability",
              new String[][] {
                {"ADMIN", "system:read", "ALL"},
                {"ADMIN", "system:operate", "ALL"},
                {"AUDITOR", "system:read", "ALL"}
              },
              clock);
          grants(
              c,
              "m3-exports",
              new String[][] {
                {"MEMBER", "report:manage", "OWN"}, {"MEMBER", "report:export", "ALL"}
              },
              clock);
          for (int slot = 1; slot <= 10; slot++)
            Sql.update(
                c,
                "INSERT INTO job_slot(slot_no) SELECT ? WHERE NOT EXISTS(SELECT 1 FROM job_slot"
                    + " WHERE slot_no=?)",
                slot,
                slot);
          return null;
        });
  }

  private static void grants(Connection c, String migration, String[][] grants, Clock clock)
      throws SQLException {
    try (var statement = Sql.prepare(c, "SELECT code FROM app_migration WHERE code=?", migration);
        var rows = statement.executeQuery()) {
      if (rows.next()) return;
    }
    int changed = 0;
    // 只为新增权限补齐默认分配，已有工作区的其他角色配置保持原样。
    for (String[] grant : grants)
      changed +=
          Sql.update(
              c,
              "INSERT INTO auth_grant(role_code,permission_code,scope_kind,scope_ref) SELECT ?,?,?"
                  + " ,'' WHERE EXISTS(SELECT 1 FROM auth_role WHERE code=?) AND NOT EXISTS(SELECT"
                  + " 1 FROM auth_grant WHERE role_code=? AND permission_code=? AND scope_kind=?"
                  + " AND scope_ref='')",
              grant[0],
              grant[1],
              grant[2],
              grant[0],
              grant[0],
              grant[1],
              grant[2]);
    if (changed > 0) Sql.update(c, "UPDATE auth_policy SET revision=revision+1 WHERE singleton=1");
    Sql.update(c, "INSERT INTO app_migration VALUES(?,?)", migration, LocalDateTime.now(clock));
  }

  private static void gallery(Connection c, Clock clock) throws SQLException {
    try (var statement = Sql.prepare(c, "SELECT code FROM app_migration WHERE code='m3-gallery'");
        var rows = statement.executeQuery()) {
      if (rows.next()) return;
    }
    Sql.update(
        c,
        "INSERT INTO listing_photo SELECT id,0,image_path FROM listing l WHERE NOT EXISTS(SELECT 1"
            + " FROM listing_photo p WHERE p.listing_id=l.id)");
    Sql.update(
        c,
        "INSERT INTO order_photo SELECT id,0,snapshot_image FROM trade_order o WHERE NOT"
            + " EXISTS(SELECT 1 FROM order_photo p WHERE p.order_id=o.id)");
    Sql.update(c, "INSERT INTO app_migration VALUES('m3-gallery',?)", LocalDateTime.now(clock));
  }
}

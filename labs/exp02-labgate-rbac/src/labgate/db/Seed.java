package labgate.db;

import java.util.*;
import labgate.security.Passwords;

/** 在演示空库中建立样例；已有数据库沿用持久化的授权与业务数据。 */
public final class Seed {
  private Seed() {}

  public static void ensure(Database db, boolean demo) {
    db.tx(
        c -> {
          if (Sql.number(c, "SELECT COUNT(*) FROM app_meta WHERE meta_key='schema'") > 0)
            return null;
          Sql.update(c, "INSERT INTO app_meta VALUES('schema','1')");
          Sql.update(c, "INSERT INTO app_meta VALUES('dataset',?)", demo ? "demo" : "main");
          Sql.update(c, "INSERT INTO lab VALUES('L001','智能计算实验室'),('L002','数字媒体实验室')");
          String[][] roles = {
            {"R001", "校园用户"}, {"R002", "实验室管理员"}, {"R003", "权限管理员"}, {"R004", "审计员"}
          };
          for (String[] r : roles)
            Sql.update(c, "INSERT INTO app_role VALUES(?,?,TRUE,TRUE)", r[0], r[1]);
          Sql.update(c, "INSERT INTO role_edge VALUES('R002','R001')");
          Sql.update(c, "INSERT INTO role_conflict VALUES('R003','R004')");
          String[][] perms = {
            {"menu:lab", "设备与借用", "MENU"},
            {"menu:admin", "权限治理", "MENU"},
            {"asset:read", "查看设备", "RESOURCE"},
            {"asset:manage", "管理设备", "OPERATION"},
            {"loan:apply", "提交借用申请", "OPERATION"},
            {"loan:read", "查看借用记录", "DATA"},
            {"loan:approve", "审批借用申请", "OPERATION"},
            {"loan:issue", "领用确认", "OPERATION"},
            {"loan:return", "归还确认", "OPERATION"},
            {"loan:cancel", "取消本人申请", "OPERATION"},
            {"iam:manage", "维护用户与授权", "OPERATION"},
            {"audit:read", "查看审计记录", "DATA"},
            {"report:export", "导出可见借用报告", "DATA"},
            {"asset:import", "批量导入设备", "OPERATION"},
            {"job:read", "查询后台任务", "DATA"},
            {"job:cancel", "取消本人任务", "OPERATION"}
          };
          for (String[] p : perms) {
            String target =
                p[0].equals("loan:apply") || p[0].startsWith("asset:")
                    ? "ASSET"
                    : p[0].startsWith("loan:") || p[0].equals("report:export")
                        ? "LOAN"
                        : p[0].startsWith("job:") ? "JOB" : "SYSTEM";
            Sql.update(
                c, "INSERT INTO permission_def VALUES(?,?,?,?,TRUE)", p[0], p[1], p[2], target);
          }
          Sql.update(
              c, "INSERT INTO permission_def VALUES('profile:manage','修改本人口令','DATA','USER',TRUE)");
          grant(c, "R001", "menu:lab", "ALL");
          grant(c, "R001", "asset:read", "ALL");
          grant(c, "R001", "loan:apply", "ALL");
          grant(c, "R001", "loan:read", "OWN");
          grant(c, "R001", "loan:cancel", "OWN");
          grant(c, "R001", "report:export", "OWN");
          for (String p :
              List.of(
                  "asset:manage",
                  "loan:read",
                  "loan:approve",
                  "loan:issue",
                  "loan:return",
                  "asset:import",
                  "report:export")) grant(c, "R002", p, "LAB");
          grant(c, "R003", "menu:admin", "ALL");
          grant(c, "R003", "iam:manage", "ALL");
          for (String p :
              List.of("audit:read", "asset:read", "loan:read", "report:export", "menu:lab"))
            grant(c, "R004", p, "ALL");
          for (String[] r : roles) {
            grant(c, r[0], "job:read", "OWN");
            grant(c, r[0], "job:cancel", "OWN");
            grant(c, r[0], "profile:manage", "OWN");
          }
          String[] names = {
            "便携示波器", "图形工作站", "数位板", "无线麦克风", "单反相机", "开发板套装", "投影仪", "录音笔", "3D打印机", "工业相机",
            "逻辑分析仪", "摄像稳定器"
          };
          for (int i = 0; i < names.length; i++)
            Sql.update(
                c,
                "INSERT INTO asset VALUES(?,?,?,'AVAILABLE',1)",
                String.format(java.util.Locale.ROOT, "E%03d", i + 1),
                names[i],
                i < 6 ? "L001" : "L002");
          if (demo) {
            String pass = Passwords.hash("Demo123!".toCharArray());
            String[][] users = {
              {"U001", "admin", "杨老师", "L001", "R003"},
              {"U002", "lin", "林同学", "L001", "R001"},
              {"U003", "zhou", "周老师", "L001", "R002"},
              {"U004", "chen", "陈老师", "L002", "R002"},
              {"U005", "audit", "审计员", "L001", "R004"},
              {"U006", "xia", "夏同学", "L002", "R001"}
            };
            for (String[] u : users) {
              Sql.update(
                  c, "INSERT INTO app_user VALUES(?,?,?,?,TRUE,?)", u[0], u[1], u[2], u[3], pass);
              Sql.update(c, "INSERT INTO user_role VALUES(?,?)", u[0], u[4]);
            }
            Sql.update(c, "INSERT INTO lab_manager VALUES('U003','L001'),('U004','L002')");
            String time = java.time.Instant.now().toString();
            String[][] historical = {
              {"B001", "E001", "U002", "L001", "课程实验", "SUBMITTED"},
              {"B002", "E007", "U006", "L002", "课程展示", "APPROVED"},
              {"B003", "E002", "U002", "L001", "图形计算练习", "RETURNED"},
              {"B004", "E008", "U006", "L002", "声音采集练习", "BORROWED"},
              {"B005", "E003", "U003", "L001", "教学准备", "SUBMITTED"}
            };
            for (String[] h : historical)
              Sql.update(
                  c,
                  "INSERT INTO loan VALUES(?,?,?,?,?,?,?,1)",
                  h[0],
                  h[1],
                  h[2],
                  h[3],
                  h[4],
                  h[5],
                  time);
            Sql.update(c, "UPDATE asset SET status='RESERVED' WHERE id='E007'");
            Sql.update(c, "UPDATE asset SET status='BORROWED' WHERE id='E008'");
          }
          return null;
        });
  }

  private static void grant(java.sql.Connection c, String role, String permission, String scope)
      throws java.sql.SQLException {
    Sql.update(c, "INSERT INTO role_grant VALUES(?,?,?,'')", role, permission, scope);
  }
}

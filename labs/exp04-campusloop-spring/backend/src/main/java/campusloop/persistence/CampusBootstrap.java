package campusloop.persistence;

import campusloop.application.Passwords;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

// 将旧演示空间收敛为三类账号，历史商品、消息和订单保留原主键。
public final class CampusBootstrap {
  private CampusBootstrap() {}

  public static void initialize(Database database, Clock clock, boolean demo) throws IOException {
    Map<String, String> credentials = new LinkedHashMap<>();
    database.governance(
        c -> {
          try (var s =
                  Sql.prepare(
                      c, "SELECT code FROM app_migration WHERE code='m3-campus-admission'");
              var r = s.executeQuery()) {
            if (r.next()) return null;
          }
          // 旧审计与校区审核角色留作历史引用，停止分配；三类账号之间不继承交易能力。
          Sql.update(c, "DELETE FROM auth_role_edge");
          Sql.update(
              c, "DELETE FROM auth_user_role WHERE role_code IN ('AUDITOR','CAMPUS_REVIEWER')");
          Sql.update(
              c, "UPDATE auth_role SET enabled=FALSE WHERE code IN ('AUDITOR','CAMPUS_REVIEWER')");
          Sql.update(c, "UPDATE auth_role SET label='管理员' WHERE code='ADMIN'");
          Sql.update(c, "UPDATE auth_role SET label='审核员' WHERE code='REVIEWER'");
          Sql.update(c, "UPDATE app_user SET account_kind='ADMIN' WHERE initial_role='ADMIN'");
          Sql.update(
              c,
              "UPDATE app_user SET account_kind='REVIEWER' WHERE initial_role IN"
                  + " ('REVIEWER','CAMPUS_REVIEWER','AUDITOR')");
          Sql.update(
              c,
              "UPDATE app_user SET enabled=FALSE WHERE initial_role IN"
                  + " ('CAMPUS_REVIEWER','AUDITOR')");
          Sql.update(
              c,
              "DELETE FROM auth_user_role WHERE user_id IN (SELECT id FROM app_user WHERE"
                  + " account_kind<>'MEMBER') AND role_code='MEMBER'");
          for (String permission :
              new String[] {
                "review:read",
                "review:write",
                "audit:read",
                "order:read",
                "report:manage",
                "report:export"
              })
            Sql.update(
                c,
                "INSERT INTO auth_grant(role_code,permission_code,scope_kind,scope_ref) SELECT"
                    + " 'ADMIN',?,'ALL','' WHERE NOT EXISTS(SELECT 1 FROM auth_grant WHERE"
                    + " role_code='ADMIN' AND permission_code=? AND scope_kind='ALL' AND"
                    + " scope_ref='')",
                permission,
                permission);
          if (demo) {
            // 演示商品同时支持两条履约路径，既有订单继续保留各自的自提快照。
            Sql.update(c, "UPDATE listing SET delivery_modes='BOTH' WHERE id IN (1,3)");
            String[][] students = {
              {"suqing", "20240001"},
              {"linran", "20240002"},
              {"zhouan", "20240003"},
              {"chenlu", "20240004"}
            };
            for (var student : students)
              Sql.update(
                  c,
                  "UPDATE app_user SET username=? WHERE username=? AND account_kind='MEMBER'",
                  student[1],
                  student[0]);
            String[][] roster = {
              {"20240001", "苏晴", "虎溪校区"},
              {"20240002", "林然", "虎溪校区"},
              {"20240003", "周安", "虎溪校区"},
              {"20240004", "陈鹿", "沙坪坝校区"},
              {"20240005", "新同学", "沙坪坝校区"}
            };
            for (var student : roster)
              Sql.update(
                  c,
                  "INSERT INTO"
                      + " student_roster(student_no,display_name,campus,credential_hash,activated_user_id)"
                      + " VALUES(?,?,?,?,(SELECT id FROM app_user WHERE username=?))",
                  student[0],
                  student[1],
                  student[2],
                  Passwords.digest("Campus-" + student[0]),
                  student[0]);
          }
          try (var s =
                  Sql.prepare(
                      c,
                      "SELECT COUNT(*) FROM app_user WHERE account_kind='ADMIN' AND enabled=TRUE");
              var r = s.executeQuery()) {
            r.next();
            if (r.getInt(1) == 0) {
              String password =
                  System.getProperty("campusloop.admin.password", "Init-" + UUID.randomUUID());
              long id =
                  Sql.insert(
                      c,
                      "INSERT INTO"
                          + " app_user(username,display_name,password_hash,avatar_color,campus,account_kind,initial_role)"
                          + " VALUES('admin','管理员',?,'mint','虎溪校区','ADMIN','ADMIN')",
                      Passwords.hash(password));
              Sql.update(c, "INSERT INTO auth_user_role VALUES(?,'ADMIN')", id);
              credentials.put("admin", password);
            }
          }
          Sql.update(c, "UPDATE auth_policy SET revision=revision+1 WHERE singleton=1");
          Sql.update(
              c,
              "INSERT INTO app_migration VALUES('m3-campus-admission',?)",
              LocalDateTime.now(clock));
          return null;
        });
    if (!credentials.isEmpty()) {
      StringBuilder text = new StringBuilder("CampusLoop本地初始化账号\n请在本机保管此文件，使用管理员入口登录。\n");
      credentials.forEach(
          (name, password) -> text.append(name).append(" : ").append(password).append('\n'));
      Files.writeString(
          database.directory().resolve("initial-accounts.txt"), text, StandardCharsets.UTF_8);
    }
    if (demo) {
      showcase(database, clock);
      DemoGalleries.initialize(database, clock);
      DemoActivity.initialize(database, clock);
    }
  }

  // 演示待审样例只补入一次，之后保留用户实际审核、编辑和下架的结果。
  private static void showcase(Database database, Clock clock) {
    database.governance(
        c -> {
          try (var s =
                  Sql.prepare(c, "SELECT code FROM app_migration WHERE code='m3-review-showcase'");
              var r = s.executeQuery()) {
            if (r.next()) return null;
          }
          String[][] samples = {
            {
              "901",
              "可调节桌面台灯 · 暖光款",
              "life",
              "虎溪校区",
              "图书馆南门",
              "59",
              "良好",
              "灯臂转轴有轻微使用痕迹。",
              "暖光适合晚间阅读，灯臂和亮度调节正常。附电源线，可自提时通电检查。",
              "lamp",
              "2",
              "BOTH"
            },
            {
              "902",
              "无线头戴耳机 · 附收纳袋",
              "digital",
              "虎溪校区",
              "竹园食堂前",
              "180",
              "近新",
              "",
              "耳罩已清洁，蓝牙连接和按键正常，附充电线与收纳袋。可以见面试听。",
              "headphones",
              "3",
              "PICKUP"
            },
            {
              "903",
              "英文读物 · 整组转让",
              "books",
              "沙坪坝校区",
              "",
              "36",
              "良好",
              "部分页角有折痕，少量铅笔标记。",
              "英文阅读练习用书，书页完整，成色与使用痕迹已说明。支持快递寄送。",
              "books",
              "4",
              "COURIER"
            }
          };
          var now = LocalDateTime.now(clock);
          for (var item : samples) {
            long id = Long.parseLong(item[0]), seller = Long.parseLong(item[10]);
            // 只向约定的演示账号补样例，旧工作区中的其他账号继续保留原业务资料。
            String username =
                switch ((int) seller) {
                  case 2 -> "20240002";
                  case 3 -> "20240003";
                  default -> "20240004";
                };
            try (var s =
                    Sql.prepare(
                        c,
                        "SELECT id FROM app_user WHERE id=? AND username=? AND"
                            + " account_kind='MEMBER' AND enabled=TRUE AND frozen=FALSE",
                        seller,
                        username);
                var rows = s.executeQuery()) {
              if (!rows.next()) continue;
            }
            String image = "assets/images/" + item[9] + ".jpg";
            Sql.update(
                c,
                "INSERT INTO"
                    + " listing(id,title,category,campus,pickup_point,price,original_price,condition_grade,defects,description,image_path,seller_id,status,published_at,delivery_modes)"
                    + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,'PENDING_REVIEW',?,?)",
                id,
                item[1],
                item[2],
                item[3],
                item[4],
                new java.math.BigDecimal(item[5]),
                new java.math.BigDecimal(item[5]),
                item[6],
                item[7],
                item[8],
                image,
                seller,
                now,
                item[11]);
            GalleryStore.replace(c, id, java.util.List.of(image));
            Sql.update(
                c,
                "INSERT INTO"
                    + " listing_event(listing_id,actor_id,action,label,reason,from_status,to_status,content_version,created_at)"
                    + " VALUES(?,?,'submit','提交商品审核','演示商品已提交，等待核对照片、成色与交易方式。','','PENDING_REVIEW',1,?)",
                id,
                seller,
                now);
          }
          Sql.update(c, "INSERT INTO app_migration VALUES('m3-review-showcase',?)", now);
          return null;
        });
  }
}

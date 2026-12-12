package campusloop.persistence;

import campusloop.application.Passwords;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.h2.tools.RunScript;

// 仅向独立的演示数据空间初始化虚拟账户、商品和可追溯的交易过程。
public final class SeedData {
  private SeedData() {}

  public static void initialize(Database database, Clock clock, boolean demo) throws IOException {
    try (var stream = SeedData.class.getResourceAsStream("/schema.sql")) {
      if (stream == null) throw new IOException("缺少schema.sql");
      String schema = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
      database.read(
          connection -> {
            RunScript.execute(connection, new java.io.StringReader(schema));
            return null;
          });
    }
    if (!demo
        || database.read(
            connection -> {
              try (var statement = connection.prepareStatement("SELECT COUNT(*) FROM app_user");
                  var rows = statement.executeQuery()) {
                rows.next();
                return rows.getInt(1) > 0;
              }
            })) {
      campusloop.authorization.AuthorizationBootstrap.initialize(database, demo);
      campusloop.reliability.InfrastructureBootstrap.initialize(database, clock);
      CampusBootstrap.initialize(database, clock, demo);
      if (demo) DemoCreditSeed.initialize(database, clock);
      return;
    }
    List<String> hashes = new ArrayList<>();
    for (int index = 0; index < 6; index++) hashes.add(Passwords.hash("Demo123!"));
    database.transaction(
        connection -> {
          String[][] users = {
            {"suqing", "苏晴", "mint", "虎溪校区", "MEMBER"},
            {"linran", "林然", "peach", "虎溪校区", "MEMBER"},
            {"zhouan", "周安", "blue", "虎溪校区", "MEMBER"},
            {"chenlu", "陈鹿", "lavender", "沙坪坝校区", "MEMBER"},
            {"review", "内容审核员", "blue", "虎溪校区", "REVIEWER"},
            {"admin", "管理员", "mint", "虎溪校区", "ADMIN"}
          };
          for (int index = 0; index < users.length; index++) {
            String[] user = users[index];
            Sql.update(
                connection,
                "INSERT INTO"
                    + " app_user(id,username,display_name,password_hash,avatar_color,campus,initial_role)"
                    + " VALUES(?,?,?,?,?,?,?)",
                index + 1,
                user[0],
                user[1],
                hashes.get(index),
                user[2],
                user[3],
                user[4]);
          }
          LocalDateTime now = LocalDateTime.now(clock);
          listing(
              connection,
              1,
              "微单相机与镜头套装",
              "digital",
              "2680",
              "5299",
              "良好",
              "机身底部有轻微使用划痕，已在描述中说明。",
              "陪我记录了很多校园日常的一套相机。\n附带两支镜头、原装电池与收纳包，适合摄影入门。\n欢迎交接时现场检查屏幕、按键和镜头。",
              "camera",
              2,
              "虎溪校区",
              "图书馆南门",
              "AVAILABLE",
              now.minusHours(2));
          listing(
              connection,
              2,
              "头戴式无线耳机 · 深灰",
              "digital",
              "260",
              "699",
              "近新",
              "",
              "日常在宿舍和自习时使用，现因更换设备转让。\n耳罩整洁，附充电线和收纳袋。交接时可连接试听。",
              "headphones",
              3,
              "虎溪校区",
              "图书馆南门",
              "AVAILABLE",
              now.minusHours(3));
          listing(
              connection,
              3,
              "可调节桌面台灯",
              "life",
              "65",
              "129",
              "良好",
              "灯罩边缘有一处小磕碰，不影响调节。",
              "金属灯罩，角度可调，暖光适合晚间阅读。\n宿舍整理转让，电源线和开关均可现场检查。",
              "lamp",
              4,
              "沙坪坝校区",
              "主教学楼前",
              "AVAILABLE",
              now.minusHours(5));
          listing(
              connection,
              4,
              "英文商业读物 · 整组转让",
              "books",
              "68",
              "320",
              "良好",
              "部分页面有铅笔笔记与折角。",
              "关于创业、产品与习惯养成的一组英文读物。\n适合课外阅读，书脊完整。整组转让，可当面翻阅后确认。",
              "books",
              2,
              "虎溪校区",
              "第一教学楼",
              "AVAILABLE",
              now.minusHours(7));
          listing(
              connection,
              5,
              "轻便通勤双肩包 · 藏蓝",
              "life",
              "89",
              "239",
              "近新",
              "",
              "简洁的藏蓝色双肩包，适合上课和短途出行。\n有独立电脑夹层，拉链与肩带可当面检查。",
              "backpack",
              3,
              "虎溪校区",
              "竹园食堂前",
              "AVAILABLE",
              now.minusHours(9));
          listing(
              connection,
              6,
              "白色城市通勤自行车",
              "sports",
              "480",
              "1299",
              "可用",
              "车架有日常划痕，建议交接时试骑。",
              "校园通勤使用，坐垫高度可调。\n毕业整理转让，车锁随车。交接时请检查刹车、车胎并试骑。",
              "bicycle",
              4,
              "沙坪坝校区",
              "主教学楼前",
              "AVAILABLE",
              now.minusHours(11));
          listing(
              connection,
              7,
              "轻薄无线键盘 · 白色",
              "digital",
              "160",
              "399",
              "良好",
              "空格键表面有轻微使用痕迹。",
              "轻薄布局，适合宿舍学习桌。\n按键、蓝牙连接与电池状态均支持现场检查。",
              "keyboard",
              2,
              "虎溪校区",
              "图书馆南门",
              "AVAILABLE",
              now.minusHours(14));
          listing(
              connection,
              8,
              "智能手表 · 浅色表带",
              "digital",
              "120",
              "369",
              "近新",
              "",
              "浅色表带，外观简洁，适合日常佩戴。\n附收纳盒，显示、充电和表带状态可在交接时检查。",
              "watch",
              3,
              "虎溪校区",
              "第一教学楼",
              "AVAILABLE",
              now.minusHours(17));
          listing(
              connection,
              9,
              "头戴式无线耳机 · 深灰",
              "digital",
              "260",
              "699",
              "近新",
              "",
              "已与买家约定在图书馆南门交接。",
              "headphones",
              2,
              "虎溪校区",
              "图书馆南门",
              "RESERVED",
              now.minusDays(1));
          listing(
              connection,
              10,
              "轻薄无线键盘 · 白色",
              "digital",
              "150",
              "399",
              "良好",
              "空格键表面有轻微使用痕迹。",
              "已完成的一笔示例交易。",
              "keyboard",
              3,
              "虎溪校区",
              "第一教学楼",
              "SOLD",
              now.minusDays(3));
          order(connection, 1, 9, 1, "WAITING_HANDOVER", now.minusHours(1));
          Sql.update(connection, "INSERT INTO active_reservation VALUES(9,1)");
          event(connection, 1, 1, "create", "买家发起交易", "商品已为本订单预订，等待卖家接单。", now.minusHours(1));
          event(
              connection, 1, 2, "accept", "卖家已接单", "请双方确认交接安排，到约定地点当面检查商品。", now.minusMinutes(48));
          order(connection, 2, 10, 1, "COMPLETED", now.minusDays(2));
          event(connection, 2, 1, "create", "买家发起交易", "订单建立，并保存商品内容快照。", now.minusDays(2));
          event(connection, 2, 3, "accept", "卖家已接单", "双方确认交接安排。", now.minusDays(2).plusMinutes(20));
          event(
              connection,
              2,
              3,
              "handover",
              "卖家已交付",
              "商品已完成线下交接，等待买家确认。",
              now.minusDays(1).minusHours(3));
          event(
              connection,
              2,
              1,
              "confirm",
              "买家确认完成",
              "交易完成，商品标记为已售出。",
              now.minusDays(1).minusHours(2));
          Sql.update(connection, "INSERT INTO favorite VALUES(1,2,?),(1,5,?)", now, now);
          Sql.update(
              connection,
              "INSERT INTO user_message(user_id,order_id,title,body,created_at) VALUES(1,1,?,?,?)",
              "卖家已接单，准备见面吧",
              "林然已接受你的耳机订单。请在订单页查看交接点与交易进度。",
              now.minusMinutes(48));
          Sql.update(
              connection,
              "INSERT INTO user_message(user_id,title,body,created_at) VALUES(1,?,?,?)",
              "欢迎来到CampusLoop",
              "这里是独立演示空间。商品、账号和交易记录均为演示数据，你可以放心体验。",
              now.minusDays(1));
          return null;
        });
    campusloop.authorization.AuthorizationBootstrap.initialize(database, demo);
    campusloop.reliability.InfrastructureBootstrap.initialize(database, clock);
    CampusBootstrap.initialize(database, clock, demo);
    DemoCreditSeed.initialize(database, clock);
  }

  private static void listing(
      Connection connection,
      long id,
      String title,
      String category,
      String price,
      String original,
      String condition,
      String defects,
      String description,
      String image,
      long seller,
      String campus,
      String pickup,
      String status,
      LocalDateTime published)
      throws SQLException {
    Sql.update(
        connection,
        "INSERT INTO"
            + " listing(id,title,category,campus,pickup_point,price,original_price,condition_grade,defects,description,image_path,seller_id,status,published_at)"
            + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
        id,
        title,
        category,
        campus,
        pickup,
        new java.math.BigDecimal(price),
        new java.math.BigDecimal(original),
        condition,
        defects,
        description,
        "assets/images/" + image + ".jpg",
        seller,
        status,
        published);
  }

  private static void order(
      Connection connection, long id, long listing, long buyer, String status, LocalDateTime time)
      throws SQLException {
    Sql.update(
        connection,
        "INSERT INTO"
            + " trade_order(id,listing_id,buyer_id,seller_id,status,snapshot_title,snapshot_price,snapshot_condition,snapshot_defects,snapshot_image,snapshot_campus,snapshot_pickup,content_version,created_at,updated_at,snapshot_model,snapshot_category,snapshot_description)"
            + " SELECT"
            + " ?,id,?,seller_id,?,title,price,condition_grade,defects,image_path,campus,pickup_point,content_version,?,?,model,category,description"
            + " FROM listing WHERE id=?",
        id,
        buyer,
        status,
        time,
        time,
        listing);
  }

  static void event(
      Connection connection,
      long order,
      long actor,
      String action,
      String title,
      String description,
      LocalDateTime time)
      throws SQLException {
    Sql.update(
        connection,
        "INSERT INTO order_event(order_id,actor_id,action,label,description,created_at)"
            + " VALUES(?,?,?,?,?,?)",
        order,
        actor,
        action,
        title,
        description,
        time);
  }
}

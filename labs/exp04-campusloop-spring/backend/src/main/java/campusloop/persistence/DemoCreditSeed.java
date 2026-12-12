package campusloop.persistence;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

final class DemoCreditSeed {
  private static final String FIRST_PEER = "credit-demo-qiaoning";
  private static final String CAMPUS = "沙坪坝校区";
  private static final String PICKUP = "主教学楼前";

  private record Sample(int peer, boolean chenSells, String title, String category, String photo,
      int price, int daysAgo, int delayMinutes, int sellerRating, int buyerRating, String cancellation) {}

  private static final List<Sample> SAMPLES = List.of(
      new Sample(0, true, "可调节阅读台灯", "life", "lamp", 55, 8, 4, 5, 5, null),
      new Sample(1, true, "白色通勤自行车", "sports", "bicycle", 380, 15, 10, 5, 5, null),
      new Sample(2, true, "微单相机与镜头", "digital", "camera", 2050, 24, -6, 4, 5, null),
      new Sample(0, false, "轻薄无线键盘", "digital", "keyboard", 120, 6, 35, 5, 5, null),
      new Sample(1, false, "英文课外读物", "books", "books", 45, 12, 0, 5, 4, null),
      new Sample(2, false, "藏蓝色通勤背包", "life", "backpack", 75, 20, 2, 5, 5, null),
      new Sample(1, false, "浅色无线键盘", "digital", "keyboard", 105, 4, 0, 0, 0, "PERSONAL_CHANGE"),
      new Sample(2, true, "浅色表带智能手表", "digital", "watch", 95, 3, 0, 0, 0, "MUTUAL"));

  private DemoCreditSeed() {}

  static void initialize(Database database, Clock clock) {
    database.transaction(c -> {
      Long chen = memberId(c, "20240004");
      // 首个样例账号与全部历史一并提交，升级旧演示库或重启均只补录一次。
      if (chen == null || memberId(c, FIRST_PEER) != null) return null;
      long[] peers = {
          createPeer(c, FIRST_PEER, "乔宁"),
          createPeer(c, "credit-demo-suhang", "苏航"),
          createPeer(c, "credit-demo-yejian", "叶简"),
      };
      Sql.update(c, "UPDATE app_user SET bio=? WHERE id=? AND bio=''", "信用画像演示账号 · 信用样例为模拟交易。", chen);
      LocalDateTime now = LocalDateTime.now(clock);
      for (var sample : SAMPLES) {
        long peer = peers[sample.peer()];
        record(c, clock, sample, sample.chenSells() ? peer : chen, sample.chenSells() ? chen : peer,
            now.minusDays(sample.daysAgo()));
      }
      return null;
    });
  }

  private static Long memberId(Connection c, String username) throws SQLException {
    try (var query = Sql.prepare(c, "SELECT id FROM app_user WHERE username=? AND account_kind='MEMBER'", username);
        var rows = query.executeQuery()) {
      return rows.next() ? rows.getLong(1) : null;
    }
  }

  private static long createPeer(Connection c, String username, String name) throws SQLException {
    // 样例交易对象无学号绑定和有效密码，只作为演示交易的参与人。
    return Sql.insert(c, """
        INSERT INTO app_user(username,display_name,password_hash,avatar_color,campus) VALUES(?,?,'!','blue',?)
        """, username, name, CAMPUS);
  }

  // 每笔演示交易保存订单、交接和评价依据，供买卖画像按真实记录路径聚合。
  private static void record(Connection c, Clock clock, Sample sample, long buyer, long seller, LocalDateTime closed)
      throws SQLException {
    boolean completed = sample.cancellation() == null;
    var created = closed.minusDays(1);
    var meeting = closed.minusHours(1);
    var checked = meeting.plusMinutes(sample.delayMinutes());
    long listing = Sql.insert(c, """
        INSERT INTO listing(title,category,campus,pickup_point,price,original_price,condition_grade,defects,description,
          image_path,seller_id,status,published_at)
        VALUES(?,?,?,?,?,?,'良好','有轻微使用痕迹。','演示样例，支持当面验货。',?,?,?,?)
        """, sample.title() + "（信用样例）", sample.category(), CAMPUS, PICKUP, sample.price(), sample.price(),
        "assets/images/" + sample.photo() + ".jpg", seller, completed ? "SOLD" : "WITHDRAWN", created.minusDays(1));
    long initiator = "MUTUAL".equals(sample.cancellation()) ? seller : buyer;
    // 从样例商品生成下单快照。历史记录齐全，画像仍由正式聚合查询计算。
    long order = Sql.insert(c, """
        INSERT INTO trade_order(listing_id,buyer_id,seller_id,status,snapshot_title,snapshot_price,snapshot_condition,
          snapshot_defects,snapshot_image,snapshot_campus,snapshot_pickup,content_version,created_at,updated_at,
          snapshot_model,snapshot_category,snapshot_description,pickup_handed_at,cancelled_by,cancellation_reason)
        SELECT id,?,seller_id,?,title,price,condition_grade,defects,image_path,campus,pickup_point,
          content_version,?,?,model,category,description,?,?,? FROM listing WHERE id=?
        """, buyer, completed ? "COMPLETED" : "CANCELLED", created, closed,
        completed ? checked.atZone(clock.getZone()).toOffsetDateTime() : null,
        completed ? null : initiator, sample.cancellation(), listing);
    SeedData.event(c, order, buyer, "create", "买家发起交易", "已保存商品快照。", created);
    if (!completed) {
      String reason = "MUTUAL".equals(sample.cancellation()) ? "双方协商取消。" : "发起方个人计划变更。";
      SeedData.event(c, order, initiator, "cancel", "交易已取消", reason, closed);
      return;
    }
    Sql.update(c, "INSERT INTO order_meeting(order_id,proposer_id,starts_at,place,confirmed,version) VALUES(?,?,?,?,TRUE,2)",
        order, buyer, meeting.atZone(clock.getZone()).toOffsetDateTime(), PICKUP);
    Sql.update(c, """
        INSERT INTO trade_feedback(order_id,buyer_id,seller_id,rating,content,created_at,condition_matched)
        VALUES(?,?,?,?,'成色和描述一致，交接顺利。',?,TRUE)
        """, order, buyer, seller, sample.sellerRating(), closed.plusMinutes(10));
    Sql.update(c, "INSERT INTO trade_buyer_feedback(order_id,rating,created_at) VALUES(?,?,?)",
        order, sample.buyerRating(), closed.plusMinutes(12));
    SeedData.event(c, order, seller, "accept", "卖家已接单", "双方约定自提交接。", created.plusHours(1));
    SeedData.event(c, order, seller, "handover", "卖家已交付", "双方在现场完成核码。", checked);
    SeedData.event(c, order, buyer, "confirm", "买家确认完成", "已完成交易。", closed);
  }
}

package campusloop.persistence;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

// 与启动迁移一同执行，给新建及既有演示库补齐可操作的发布和会话样例。
final class DemoActivity {
  private static final String MIGRATION = "m4-demo-activity";

  private DemoActivity() {}

  static void initialize(Database database, Clock clock) {
    database.governance(c -> {
      try (var statement = Sql.prepare(c, "SELECT code FROM app_migration WHERE code=?", MIGRATION);
          var rows = statement.executeQuery()) {
        if (rows.next()) return null;
      }
      var now = LocalDateTime.now(clock);
      if (demoUser(c, 1, "20240001") && demoUser(c, 2, "20240002")) {
        addListing(c, 904, "浅色机械键盘 · 84键", "digital", "keyboard", "159", "良好",
            "空格键有轻微打油。", "附数据线，按键均可正常使用。支持在图书馆南门试用。",
            "84键有线版", "AVAILABLE", now.minusHours(8));
        addListing(c, 905, "暖光阅读台灯 · 待审核", "life", "lamp", "55", "近新",
            "", "灯头可调，适合宿舍阅读。暂定在图书馆南门自提。",
            "", "PENDING_REVIEW", now.minusHours(2));
        addListing(c, 906, "智能手表 · 含充电线", "digital", "watch", "99", "良好",
            "表带轻微磨损。", "屏幕和充电功能正常，已下架整理成色照片。",
            "", "WITHDRAWN", now.minusDays(2));
        conversation(c, 91, 9, 1, 2, now.minusMinutes(34),
            "今晚七点到图书馆南门方便吗？我想现场试听一下。", "可以，我会带上充电线。到了就在这儿发消息。", "好，试听确认后我会出示交接码。");
        conversation(c, 92, 1, 1, 2, now.minusMinutes(49),
            "相机套装里的两只镜头可以一起试拍吗？", "可以，机身和两只镜头都带来，电池我会提前充好。", "好的，我想先看看对焦和屏幕的状态。");
        conversation(c, 93, 904, 2, 1, now.minusMinutes(19),
            "你好，键盘能带去图书馆南门试打吗？", "可以，我会带数据线，现场试一下按键和空格键。", "好，我们在南门碰面再确认。");
        Sql.update(c, """
            INSERT INTO user_message(user_id,listing_id,title,body,created_at)
            SELECT 1,id,?,?,? FROM listing WHERE id=904 AND seller_id=1 AND status='AVAILABLE'
            """, "键盘已通过审核", "你的浅色机械键盘已在集市展示，可以到“我的发布”查看。", now.minusHours(7));
        Sql.update(c, """
            INSERT INTO user_message(user_id,order_id,title,body,created_at)
            SELECT 2,id,?,?,? FROM trade_order WHERE id=1 AND seller_id=2 AND status='WAITING_HANDOVER'
            """, "耳机订单等待交接", "买家可在订单页出示自提交接码，验货后由你核验。", now.minusMinutes(26));
      }
      Sql.update(c, "INSERT INTO app_migration VALUES(?,?)", MIGRATION, now);
      return null;
    });
  }

  private static boolean demoUser(Connection c, long id, String account) throws SQLException {
    try (var statement = Sql.prepare(c,
        "SELECT id FROM app_user WHERE id=? AND username=? AND account_kind='MEMBER'", id, account);
        var rows = statement.executeQuery()) {
      return rows.next();
    }
  }

  private static void addListing(Connection c, long id, String title, String category, String image,
      String price, String condition, String wear, String description, String model, String status,
      LocalDateTime at) throws SQLException {
    String photo = "assets/images/" + image + ".jpg";
    var amount = new BigDecimal(price);
    int added = Sql.update(c, """
        INSERT INTO listing(id,title,category,campus,pickup_point,price,original_price,condition_grade,
          defects,description,image_path,seller_id,status,published_at,delivery_modes,model)
        SELECT ?,?,?,'虎溪校区','图书馆南门',?,?,?,?,?,?,1,?,?,'PICKUP',?
        WHERE NOT EXISTS(SELECT 1 FROM listing WHERE id=?)
        """, id, title, category, amount, amount, condition, wear, description, photo, status, at, model, id);
    if (added == 0) return;
    GalleryStore.replace(c, id, List.of(photo));
    listingEvent(c, id, 1, "submit", "提交商品审核", "", "PENDING_REVIEW", at);
    if (!"PENDING_REVIEW".equals(status)) {
      try (var statement = Sql.prepare(c, "SELECT id FROM app_user WHERE username='review'");
          var rows = statement.executeQuery()) {
        if (rows.next()) listingEvent(c, id, rows.getLong(1), "approve", "审核通过", "PENDING_REVIEW", "AVAILABLE", at.plusMinutes(3));
      }
    }
    if ("WITHDRAWN".equals(status))
      listingEvent(c, id, 1, "withdraw", "撤回商品", "AVAILABLE", status, at.plusHours(6));
  }

  private static void listingEvent(Connection c, long listing, long actor, String action, String label,
      String previous, String next, LocalDateTime at) throws SQLException {
    Sql.update(c, """
        INSERT INTO listing_event(listing_id,actor_id,action,label,reason,from_status,to_status,content_version,created_at)
        VALUES(?,?,?,?,'演示记录',?,?,1,?)
        """, listing, actor, action, label, previous, next, at);
  }

  private static void conversation(Connection c, long id, long listing, long buyer, long seller,
      LocalDateTime latest, String question, String reply, String followUp) throws SQLException {
    // 已经发生真实演示操作的会话保持原样，新增样例遵循相同的序号和参与者约束。
    var first = latest.minusMinutes(6);
    int inserted = Sql.update(c, """
        INSERT INTO inquiry_thread(id,listing_id,buyer_id,seller_id,context_title,context_image,context_price,
          context_version,context_campus,created_at,updated_at,last_sequence,buyer_read_sequence,seller_read_sequence)
        SELECT ?,id,?,seller_id,title,image_path,price,content_version,campus,?,?,3,3,1
        FROM listing WHERE id=? AND seller_id=? AND status IN ('AVAILABLE','RESERVED')
          AND NOT EXISTS(SELECT 1 FROM inquiry_thread WHERE id=? OR (listing_id=? AND buyer_id=?))
        """, id, buyer, first, latest, listing, seller, id, listing, buyer);
    if (inserted > 0) {
      Sql.update(c, """
          INSERT INTO inquiry_message(thread_id,sequence_no,sender_id,body,created_at)
          VALUES(?,1,?,?,?),(?,2,?,?,?),(?,3,?,?,?)
          """, id, buyer, question, first, id, seller, reply, first.plusMinutes(3), id, buyer, followUp, latest);
    }
  }
}

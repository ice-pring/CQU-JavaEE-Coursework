package cn.cqupulse.persistence;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 读者个人空间全量仓储（维护书签、关键词订阅、站内提醒、批注笔记与阅读历史 5 张表）。
 * 支撑登录/注册时匿名收藏幂等上云、新建订阅历史回扫与新文章观察者实时推送，
 * 所有单条操作均附带 {@code username} 行级隔离约束以杜绝 IDOR 水平越权。
 */
public final class ReaderRepository {
  /** 关键词订阅规则记录（{@code channel="全部"} 表示监听全校频道）。 */
  public record Subscription(long id, String username, String keyword, String channel, LocalDateTime createdAt) {}

  /** 订阅命中站内提醒视图（联表 {@code news_article} 附带标题、频道与来源）。 */
  public record AlertItem(long id, long articleId, String title, String channel, String sourceName,
      String matchedKeyword, boolean read, LocalDateTime createdAt) {}

  /** 读者文章个人批注视图（联表 {@code news_article}，正文上限 2000 字）。 */
  public record NoteItem(long id, long articleId, String title, String channel, String content,
      LocalDateTime updatedAt) {}

  /** 读者浏览足迹视图（联表 {@code news_article}）。 */
  public record HistoryItem(long articleId, String title, String channel, String sourceName,
      LocalDateTime publishedAt, LocalDateTime viewedAt) {}

  private final Database db;

  public ReaderRepository(Database db) {
    this.db = db;
  }

  /**
   * 生成已登录用户在 {@code reader_bookmark.client_id} 中的隔离键（{@code user:{username}}），
   * 避免与匿名浏览器随机客户端 UUID 冲突。
   */
  public static String userBookmarkKey(String username) {
    return "user:" + username;
  }

  /**
   * 单事务内将匿名浏览器 {@code X-Client-Id} 的本地收藏幂等合并至 {@code user:{username}} 云端空间
   * （跳过已存在条目以遵守 {@code uq_bookmark} 唯一约束，保留匿名原记录）。
   */
  public void mergeAnonymousBookmarks(String anonymousClientId, String username) {
    if (anonymousClientId == null || anonymousClientId.isBlank() || username == null || username.isBlank()) return;
    String userKey = userBookmarkKey(username);
    if (anonymousClientId.equals(userKey)) return;
    db.transaction(conn -> {
      List<Long> ids = new ArrayList<>();
      try (var ps = Database.prepare(conn, "SELECT article_id FROM reader_bookmark WHERE client_id = ?", anonymousClientId);
           var rs = ps.executeQuery()) {
        while (rs.next()) ids.add(rs.getLong(1));
      }
      for (Long aid : ids) {
        // 先查后插确保幂等：云端已收藏过同一篇文章则跳过，避免触发唯一约束异常
        try (var chk = Database.prepare(conn,
            "SELECT 1 FROM reader_bookmark WHERE client_id = ? AND article_id = ?", userKey, aid);
             var rs = chk.executeQuery()) {
          if (rs.next()) continue;
        }
        try (var ins = Database.prepare(conn,
            "INSERT INTO reader_bookmark (client_id, article_id, created_at) VALUES (?, ?, ?)",
            userKey, aid, Timestamp.valueOf(LocalDateTime.now()))) {
          ins.executeUpdate();
        }
      }
      return null;
    });
  }

  /**
   * 按创建倒序查询指定读者的关键词订阅规则。
   */
  public List<Subscription> listSubscriptions(String username) {
    return db.read(conn -> {
      List<Subscription> out = new ArrayList<>();
      try (var ps = Database.prepare(conn,
          "SELECT id, username, keyword, channel, created_at FROM reader_subscription WHERE username = ? ORDER BY id DESC",
          username);
           var rs = ps.executeQuery()) {
        while (rs.next()) {
          out.add(new Subscription(rs.getLong(1), rs.getString(2), rs.getString(3),
              rs.getString(4), rs.getTimestamp(5).toLocalDateTime()));
        }
      }
      return out;
    });
  }

  /**
   * 按主键正序查询全平台所有订阅规则，供新文章入库事件观察者全量匹配。
   */
  public List<Subscription> listAllSubscriptions() {
    return db.read(conn -> {
      List<Subscription> out = new ArrayList<>();
      try (var ps = conn.prepareStatement(
               "SELECT id, username, keyword, channel, created_at FROM reader_subscription ORDER BY id ASC");
           var rs = ps.executeQuery()) {
        while (rs.next()) {
          out.add(new Subscription(rs.getLong(1), rs.getString(2), rs.getString(3),
              rs.getString(4), rs.getTimestamp(5).toLocalDateTime()));
        }
      }
      return out;
    });
  }

  /**
   * 幂等新增关键词订阅（校验 2~32 字、空频道归一化为 {@code "全部"}，已存在三元组复用原 ID），
   * 并立即回扫近期最多 8 篇匹配文章生成首批站内提醒。
   */
  public Map<String, Object> addSubscriptionAndBackfill(String username, String rawKeyword, String rawChannel) {
    String keyword = rawKeyword == null ? "" : rawKeyword.trim();
    if (keyword.length() < 2 || keyword.length() > 32) {
      throw new IllegalArgumentException("订阅关键词长度需在 2~32 个字符之间。");
    }
    String channel = (rawChannel == null || rawChannel.isBlank()) ? "全部" : rawChannel.trim();
    LocalDateTime now = LocalDateTime.now();

    long subId = db.transaction(conn -> {
      // 相同 (username, keyword, channel) 幂等复用既有主键，避免触发唯一约束异常
      try (var chk = Database.prepare(conn,
          "SELECT id FROM reader_subscription WHERE username = ? AND keyword = ? AND channel = ?",
          username, keyword, channel);
           var rs = chk.executeQuery()) {
        if (rs.next()) return rs.getLong(1);
      }
      try (var ins = conn.prepareStatement("""
          INSERT INTO reader_subscription (username, keyword, channel, created_at)
          VALUES (?, ?, ?, ?)
          """, java.sql.Statement.RETURN_GENERATED_KEYS)) {
        ins.setString(1, username);
        ins.setString(2, keyword);
        ins.setString(3, channel);
        ins.setTimestamp(4, Timestamp.valueOf(now));
        ins.executeUpdate();
        try (var keys = ins.getGeneratedKeys()) {
          keys.next();
          return keys.getLong(1);
        }
      }
    });

    int matched = backfillAlertsForSubscription(username, keyword, channel, now);
    return Map.of("id", subId, "keyword", keyword, "channel", channel, "matchedCount", matched);
  }

  /**
   * 删除指定订阅规则（SQL 附带 {@code AND username = ?} 防止 IDOR 越权删除他人订阅）。
   */
  public void deleteSubscription(String username, long subId) {
    db.transaction(conn -> {
      // 行级归属校验：同时匹配 id 与 username，阻断水平越权
      try (var del = Database.prepare(conn,
          "DELETE FROM reader_subscription WHERE id = ? AND username = ?", subId, username)) {
        del.executeUpdate();
      }
      return null;
    });
  }

  /**
   * 为新建订阅回扫库中近期最多 8 篇匹配文章并幂等写入提醒，让新订阅立即呈现历史动态而非空列表。
   */
  private int backfillAlertsForSubscription(String username, String keyword, String channel, LocalDateTime now) {
    String like = "%" + keyword.toLowerCase(Locale.ROOT) + "%";
    return db.transaction(conn -> {
      List<Long> matchedArticleIds = new ArrayList<>();
      // 回扫上限 8 篇按发布时间倒序，避免泛化关键词一次性刷屏提醒列表
      String sql = "全部".equals(channel)
          ? "SELECT id FROM news_article WHERE LOWER(title) LIKE ? OR LOWER(plain_text) LIKE ? ORDER BY published_at DESC LIMIT 8"
          : "SELECT id FROM news_article WHERE channel = ? AND (LOWER(title) LIKE ? OR LOWER(plain_text) LIKE ?) ORDER BY published_at DESC LIMIT 8";
      try (var ps = "全部".equals(channel)
          ? Database.prepare(conn, sql, like, like)
          : Database.prepare(conn, sql, channel, like, like);
           var rs = ps.executeQuery()) {
        while (rs.next()) matchedArticleIds.add(rs.getLong(1));
      }
      int inserted = 0;
      for (Long aid : matchedArticleIds) {
        if (insertAlertIfAbsent(conn, username, aid, keyword, now)) inserted++;
      }
      return inserted;
    });
  }

  /**
   * 供 {@code SubscriptionAlertListener} 在新文章入库后调用：合并标题与纯文本小写匹配全平台订阅并批量落盘提醒。
   */
  public int matchSubscriptionsForNewArticle(long articleId, String channel, String title, String plainText) {
    String haystack = ((title == null ? "" : title) + "\n" + (plainText == null ? "" : plainText)).toLowerCase(Locale.ROOT);
    List<Subscription> subs = listAllSubscriptions();
    if (subs.isEmpty()) return 0;
    LocalDateTime now = LocalDateTime.now();
    return db.transaction(conn -> {
      int hits = 0;
      for (Subscription sub : subs) {
        // 频道限定校验：订阅了特定频道时跳过其他频道的文章
        if (!"全部".equals(sub.channel()) && !sub.channel().equals(channel)) continue;
        if (haystack.contains(sub.keyword().toLowerCase(Locale.ROOT))) {
          if (insertAlertIfAbsent(conn, sub.username(), articleId, sub.keyword(), now)) {
            hits++;
          }
        }
      }
      return hits;
    });
  }

  /** 在当前事务内按 {@code (username, article_id, matched_keyword)} 幂等插入单条提醒，新写入返回 {@code true}。 */
  private boolean insertAlertIfAbsent(java.sql.Connection conn, String username, long articleId,
      String keyword, LocalDateTime now) throws java.sql.SQLException {
    try (var chk = Database.prepare(conn,
        "SELECT 1 FROM reader_alert WHERE username = ? AND article_id = ? AND matched_keyword = ?",
        username, articleId, keyword);
         var rs = chk.executeQuery()) {
      if (rs.next()) return false;
    }
    try (var ins = Database.prepare(conn,
        "INSERT INTO reader_alert (username, article_id, matched_keyword, is_read, created_at) VALUES (?, ?, ?, FALSE, ?)",
        username, articleId, keyword, Timestamp.valueOf(now))) {
      ins.executeUpdate();
      return true;
    }
  }

  /**
   * 联表查询站内命中提醒（按 {@code is_read ASC, id DESC} 保证未读置顶、同类按最新倒序）。
   */
  public List<AlertItem> listAlerts(String username, int limit) {
    return db.read(conn -> {
      List<AlertItem> out = new ArrayList<>();
      String sql = """
          SELECT al.id, al.article_id, a.title, a.channel, a.source_name, al.matched_keyword, al.is_read, al.created_at
          FROM reader_alert al
          JOIN news_article a ON a.id = al.article_id
          WHERE al.username = ?
          ORDER BY al.is_read ASC, al.id DESC
          LIMIT ?
          """;
      try (var ps = Database.prepare(conn, sql, username, Math.max(1, limit));
           var rs = ps.executeQuery()) {
        while (rs.next()) {
          out.add(new AlertItem(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
              rs.getString(5), rs.getString(6), rs.getBoolean(7), rs.getTimestamp(8).toLocalDateTime()));
        }
      }
      return out;
    });
  }

  /**
   * 统计指定用户当前未读提醒数（空白用户名返回 0）。
   */
  public long countUnreadAlerts(String username) {
    if (username == null || username.isBlank()) return 0L;
    return db.read(conn -> {
      try (var ps = Database.prepare(conn,
          "SELECT COUNT(*) FROM reader_alert WHERE username = ? AND is_read = FALSE", username);
           var rs = ps.executeQuery()) {
        return rs.next() ? rs.getLong(1) : 0L;
      }
    });
  }

  /**
   * 将单条站内提醒标为已读（带 {@code AND username = ?} 防止 IDOR 越权操作他人提醒）。
   */
  public void markAlertRead(String username, long alertId) {
    db.transaction(conn -> {
      // 行级归属校验：仅允许账号修改自己的提醒状态
      try (var ps = Database.prepare(conn,
          "UPDATE reader_alert SET is_read = TRUE WHERE id = ? AND username = ?", alertId, username)) {
        ps.executeUpdate();
      }
      return null;
    });
  }

  /**
   * 批量将当前用户的全部未读提醒标记为已读。
   */
  public void markAllAlertsRead(String username) {
    db.transaction(conn -> {
      try (var ps = Database.prepare(conn,
          "UPDATE reader_alert SET is_read = TRUE WHERE username = ? AND is_read = FALSE", username)) {
        ps.executeUpdate();
      }
      return null;
    });
  }

  /**
   * 幂等记录阅读足迹（Update-Then-Insert Upsert：重复浏览仅刷新 {@code viewed_at} 浮至顶部）。
   */
  public void recordHistory(String username, long articleId) {
    LocalDateTime now = LocalDateTime.now();
    db.transaction(conn -> {
      // 先更新再插入实现幂等 Upsert，避免触发 (username, article_id) 唯一约束冲突
      try (var up = Database.prepare(conn,
          "UPDATE reader_history SET viewed_at = ? WHERE username = ? AND article_id = ?",
          Timestamp.valueOf(now), username, articleId)) {
        if (up.executeUpdate() > 0) return null;
      }
      try (var ins = Database.prepare(conn,
          "INSERT INTO reader_history (username, article_id, viewed_at) VALUES (?, ?, ?)",
          username, articleId, Timestamp.valueOf(now))) {
        ins.executeUpdate();
      }
      return null;
    });
  }

  /**
   * 联表查询当前用户的最近阅读足迹（按 {@code viewed_at DESC} 倒序）。
   */
  public List<HistoryItem> listHistory(String username, int limit) {
    return db.read(conn -> {
      List<HistoryItem> out = new ArrayList<>();
      String sql = """
          SELECT h.article_id, a.title, a.channel, a.source_name, a.published_at, h.viewed_at
          FROM reader_history h
          JOIN news_article a ON a.id = h.article_id
          WHERE h.username = ?
          ORDER BY h.viewed_at DESC
          LIMIT ?
          """;
      try (var ps = Database.prepare(conn, sql, username, Math.max(1, limit));
           var rs = ps.executeQuery()) {
        while (rs.next()) {
          out.add(new HistoryItem(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
              rs.getTimestamp(5).toLocalDateTime(), rs.getTimestamp(6).toLocalDateTime()));
        }
      }
      return out;
    });
  }

  /**
   * 清空指定用户的全部阅读历史并返回实际删除行数。
   */
  public int clearHistory(String username) {
    return db.transaction(conn -> {
      try (var del = Database.prepare(conn, "DELETE FROM reader_history WHERE username = ?", username)) {
        return del.executeUpdate();
      }
    });
  }

  /**
   * 查询指定用户针对单篇文章保存的个人批注正文。
   */
  public Optional<String> getNote(String username, long articleId) {
    return db.read(conn -> {
      try (var ps = Database.prepare(conn,
          "SELECT content FROM reader_note WHERE username = ? AND article_id = ?", username, articleId);
           var rs = ps.executeQuery()) {
        return rs.next() ? Optional.of(rs.getString(1)) : Optional.empty();
      }
    });
  }

  /**
   * 保存或更新个人批注（≤2000 字，Update-Then-Insert Upsert）；去空白后为空则自动删除既有笔记。
   */
  public void saveNote(String username, long articleId, String rawContent) {
    String content = rawContent == null ? "" : rawContent.trim();
    if (content.length() > 2000) {
      throw new IllegalArgumentException("笔记长度请控制在 2000 字以内。");
    }
    db.transaction(conn -> {
      // 清空笔记正文视为删除该篇文章的批注，保持「我的笔记」列表整洁无空记录
      if (content.isEmpty()) {
        try (var del = Database.prepare(conn,
            "DELETE FROM reader_note WHERE username = ? AND article_id = ?", username, articleId)) {
          del.executeUpdate();
        }
        return null;
      }
      LocalDateTime now = LocalDateTime.now();
      try (var up = Database.prepare(conn,
          "UPDATE reader_note SET content = ?, updated_at = ? WHERE username = ? AND article_id = ?",
          content, Timestamp.valueOf(now), username, articleId)) {
        if (up.executeUpdate() > 0) return null;
      }
      try (var ins = Database.prepare(conn,
          "INSERT INTO reader_note (username, article_id, content, updated_at) VALUES (?, ?, ?, ?)",
          username, articleId, content, Timestamp.valueOf(now))) {
        ins.executeUpdate();
      }
      return null;
    });
  }

  /**
   * 联表查询当前用户的全部个人批注笔记（按最后修改时间倒序）。
   */
  public List<NoteItem> listNotes(String username, int limit) {
    return db.read(conn -> {
      List<NoteItem> out = new ArrayList<>();
      String sql = """
          SELECT n.id, n.article_id, a.title, a.channel, n.content, n.updated_at
          FROM reader_note n
          JOIN news_article a ON a.id = n.article_id
          WHERE n.username = ?
          ORDER BY n.updated_at DESC
          LIMIT ?
          """;
      try (var ps = Database.prepare(conn, sql, username, Math.max(1, limit));
           var rs = ps.executeQuery()) {
        while (rs.next()) {
          out.add(new NoteItem(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
              rs.getString(5), rs.getTimestamp(6).toLocalDateTime()));
        }
      }
      return out;
    });
  }

  /**
   * 在单次只读连接上汇总书签、订阅、未读提醒、笔记与历史 5 项个人空间计数，减少连接借还开销。
   */
  public Map<String, Long> summaryCounts(String username) {
    return db.read(conn -> {
      Map<String, Long> out = new LinkedHashMap<>();
      out.put("bookmarks", count(conn, "SELECT COUNT(*) FROM reader_bookmark WHERE client_id = ?", userBookmarkKey(username)));
      out.put("subscriptions", count(conn, "SELECT COUNT(*) FROM reader_subscription WHERE username = ?", username));
      out.put("unreadAlerts", count(conn, "SELECT COUNT(*) FROM reader_alert WHERE username = ? AND is_read = FALSE", username));
      out.put("notes", count(conn, "SELECT COUNT(*) FROM reader_note WHERE username = ?", username));
      out.put("history", count(conn, "SELECT COUNT(*) FROM reader_history WHERE username = ?", username));
      return out;
    });
  }

  /** 单参数 {@code SELECT COUNT(*)} 计数复用助手。 */
  private static long count(java.sql.Connection conn, String sql, Object param) throws java.sql.SQLException {
    try (var ps = Database.prepare(conn, sql, param);
         var rs = ps.executeQuery()) {
      return rs.next() ? rs.getLong(1) : 0L;
    }
  }
}

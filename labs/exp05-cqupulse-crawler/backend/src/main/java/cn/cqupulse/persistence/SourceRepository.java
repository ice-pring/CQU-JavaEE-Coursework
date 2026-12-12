package cn.cqupulse.persistence;

import cn.cqupulse.domain.CrawlSource;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 校内数据源频道配置与抓取状态仓储（对应 {@code crawl_source} 表）。
 * 负责冷启动幂等预置 9 个重大校内源（含 1 个合规演示源）、维护礼貌限流策略与单轮上限，
 * 以及持久化 HTTP 304 条件请求头（{@code ETag}/{@code Last-Modified}）与抓取健康分。
 */
public final class SourceRepository {
  private final Database db;

  public SourceRepository(Database db) {
    this.db = db;
  }

  /**
   * 单事务幂等预置 9 个默认校内数据源（官网 3 个 VSB + 新闻网 5 个 CMS + 图书馆 1 个合规演示源）；
   * 已存在相同 {@code code} 时跳过，保留管理员运行期调优配置。
   */
  public void seedDefaultSources(long defaultMinIntervalMs) {
    List<Object[]> defaults = List.of(
        new Object[]{"cqu-main-zdxw", "重大新闻", "重庆大学官网", "www.cqu.edu.cn",
            "https://www.cqu.edu.cn/zdxw.htm", "CQU_MAIN", "综合新闻", true, false, defaultMinIntervalMs, 10},
        new Object[]{"cqu-main-kydt", "科研动态", "重庆大学官网", "www.cqu.edu.cn",
            "https://www.cqu.edu.cn/kydt.htm", "CQU_MAIN", "科研动态", true, false, defaultMinIntervalMs, 10},
        new Object[]{"cqu-main-tzgg", "通知公告", "重庆大学官网", "www.cqu.edu.cn",
            "https://www.cqu.edu.cn/tzgg.htm", "CQU_MAIN", "通知公告", true, false, defaultMinIntervalMs, 10},
        new Object[]{"cqu-news-news2", "综合新闻", "重庆大学新闻网", "news.cqu.edu.cn",
            "https://news.cqu.edu.cn/archives/news2/index.html", "CQU_NEWS", "综合新闻", true, false, defaultMinIntervalMs, 10},
        new Object[]{"cqu-news-trnews", "教学科研", "重庆大学新闻网", "news.cqu.edu.cn",
            "https://news.cqu.edu.cn/archives/trnews/index.html", "CQU_NEWS", "教学科研", true, false, defaultMinIntervalMs, 10},
        new Object[]{"cqu-news-xynews", "校园生活", "重庆大学新闻网", "news.cqu.edu.cn",
            "https://news.cqu.edu.cn/archives/xynews/index.html", "CQU_NEWS", "校园生活", true, false, defaultMinIntervalMs, 8},
        new Object[]{"cqu-news-lecture", "学术讲座预告", "重庆大学新闻网", "news.cqu.edu.cn",
            "https://news.cqu.edu.cn/archives/lecture/index.html", "CQU_NEWS", "学术预告", true, false, defaultMinIntervalMs, 12},
        new Object[]{"cqu-news-notice", "通知公告简报", "重庆大学新闻网", "news.cqu.edu.cn",
            "https://news.cqu.edu.cn/archives/notice/index.html", "CQU_NEWS", "通知公告", true, false, defaultMinIntervalMs, 8},
        // 图书馆源默认关闭且标记 compliance_demo，专用于合规体检与 RFC 9309 robots 拦截演示
        new Object[]{"cqu-lib-compliance", "重大图书馆（合规演示）", "重庆大学图书馆", "lib.cqu.edu.cn",
            "https://lib.cqu.edu.cn/index", "CQU_MAIN", "合规演示", false, true, defaultMinIntervalMs, 5}
    );

    db.transaction(conn -> {
      for (Object[] row : defaults) {
        // 已存在相同 code 时跳过，避免冷启动覆盖管理员运行期的限流与启停调优
        try (var check = Database.prepare(conn, "SELECT id FROM crawl_source WHERE code = ?", row[0]);
             var rs = check.executeQuery()) {
          if (rs.next()) continue;
        }
        try (var insert = Database.prepare(conn, """
            INSERT INTO crawl_source (code, name, site_name, host, list_url, parser_code, category,
              enabled, compliance_demo, min_interval_ms, max_items, last_status, last_health_score)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'IDLE', 100.0)
            """, row)) {
          insert.executeUpdate();
        }
      }
      return null;
    });
  }

  /**
   * 查询全部已配置数据源（常规采集源在前、合规演示源置末，同类按主键升序）。
   */
  public List<CrawlSource> findAll() {
    return db.read(conn -> {
      List<CrawlSource> out = new ArrayList<>();
      try (var ps = conn.prepareStatement("SELECT * FROM crawl_source ORDER BY compliance_demo ASC, id ASC");
           var rs = ps.executeQuery()) {
        while (rs.next()) out.add(map(rs));
      }
      return out;
    });
  }

  /**
   * 查询参与全量/定时调度的常规已启用数据源（显式排除 {@code compliance_demo = TRUE} 演示源）。
   */
  public List<CrawlSource> findEnabled() {
    return db.read(conn -> {
      List<CrawlSource> out = new ArrayList<>();
      try (var ps = conn.prepareStatement(
               "SELECT * FROM crawl_source WHERE enabled = TRUE AND compliance_demo = FALSE ORDER BY id ASC");
           var rs = ps.executeQuery()) {
        while (rs.next()) out.add(map(rs));
      }
      return out;
    });
  }

  /**
   * 按主键查询单个数据源配置。
   */
  public Optional<CrawlSource> findById(long id) {
    return db.read(conn -> {
      try (var ps = Database.prepare(conn, "SELECT * FROM crawl_source WHERE id = ?", id);
           var rs = ps.executeQuery()) {
        return rs.next() ? Optional.of(map(rs)) : Optional.empty();
      }
    });
  }

  /**
   * 按全局唯一业务编码（如 {@code cqu-main-zdxw}）查询单个数据源。
   */
  public Optional<CrawlSource> findByCode(String code) {
    return db.read(conn -> {
      try (var ps = Database.prepare(conn, "SELECT * FROM crawl_source WHERE code = ?", code);
           var rs = ps.executeQuery()) {
        return rs.next() ? Optional.of(map(rs)) : Optional.empty();
      }
    });
  }

  /**
   * 更新启用开关、礼貌间隔与单轮条数上限；持久层二次钳制（间隔 ≥800ms、条数 1~30）防止绕过控制层校验。
   */
  public void updateConfig(long id, boolean enabled, long minIntervalMs, int maxItems) {
    db.transaction(conn -> {
      // 二次防线钳制，保障即使绕过 Controller 校验也不对校内站点产生高频冲击
      try (var ps = Database.prepare(conn,
          "UPDATE crawl_source SET enabled = ?, min_interval_ms = ?, max_items = ? WHERE id = ?",
          enabled, Math.max(800L, minIntervalMs), Math.max(1, Math.min(30, maxItems)), id)) {
        ps.executeUpdate();
      }
      return null;
    });
  }

  /**
   * 回写单轮采集完成后的缓存头、时间、终态与健康分；
   * 使用 {@code COALESCE} 确保命中 304 或未返回新头时传入 {@code null} 仍保留上次 {@code ETag}/{@code Last-Modified}。
   */
  public void recordCrawlOutcome(long id, String etag, String lastModified, LocalDateTime crawledAt,
      String status, double healthScore) {
    db.transaction(conn -> {
      try (var ps = Database.prepare(conn, """
          UPDATE crawl_source
          SET last_etag = COALESCE(?, last_etag),
              last_modified = COALESCE(?, last_modified),
              last_crawled_at = ?,
              last_status = ?,
              last_health_score = ?
          WHERE id = ?
          """, etag, lastModified, Timestamp.valueOf(crawledAt), status, healthScore, id)) {
        ps.executeUpdate();
      }
      return null;
    });
  }

  /**
   * 清空指定数据源的 {@code ETag} 与 {@code Last-Modified} 缓存凭证，强制下次采集完整拉取列表页。
   */
  public void clearHttpCache(long id) {
    db.transaction(conn -> {
      try (var ps = Database.prepare(conn,
          "UPDATE crawl_source SET last_etag = NULL, last_modified = NULL WHERE id = ?", id)) {
        ps.executeUpdate();
      }
      return null;
    });
  }

  /** 将 {@code crawl_source} 结果集行映射为 {@link CrawlSource}。 */
  private CrawlSource map(ResultSet rs) throws SQLException {
    Timestamp ts = rs.getTimestamp("last_crawled_at");
    return new CrawlSource(
        rs.getLong("id"),
        rs.getString("code"),
        rs.getString("name"),
        rs.getString("site_name"),
        rs.getString("host"),
        rs.getString("list_url"),
        rs.getString("parser_code"),
        rs.getString("category"),
        rs.getBoolean("enabled"),
        rs.getBoolean("compliance_demo"),
        rs.getLong("min_interval_ms"),
        rs.getInt("max_items"),
        rs.getString("last_etag"),
        rs.getString("last_modified"),
        ts == null ? null : ts.toLocalDateTime(),
        rs.getString("last_status"),
        rs.getDouble("last_health_score"));
  }
}

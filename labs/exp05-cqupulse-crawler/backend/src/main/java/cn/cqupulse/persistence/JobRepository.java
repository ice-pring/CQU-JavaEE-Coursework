package cn.cqupulse.persistence;

import cn.cqupulse.domain.CrawlJob;
import cn.cqupulse.domain.CrawlLog;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 采集任务状态机与合规审计日志仓储（对应 {@code crawl_job} 与 {@code crawl_log} 表）。
 * 持久化任务从 {@code QUEUED}/{@code RUNNING} 到终态的完整指标，并承接观察者 {@code AuditLogListener}
 * 写入的 robots/SSRF 合规拦截、304 省流与去重审计日志。
 */
public final class JobRepository {
  private final Database db;

  public JobRepository(Database db) {
    this.db = db;
  }

  /**
   * 创建新采集任务初始记录并返回带自增主键的 {@link CrawlJob}（批量或系统任务 {@code sourceId} 可为 {@code null}）。
   */
  public CrawlJob create(Long sourceId, String sourceCode, String sourceName, String triggerType,
      String status, LocalDateTime startedAt) {
    return db.transaction(conn -> {
      try (var ps = conn.prepareStatement("""
          INSERT INTO crawl_job (source_id, source_code, source_name, trigger_type, status, started_at, summary)
          VALUES (?, ?, ?, ?, ?, ?, '')
          """, Statement.RETURN_GENERATED_KEYS)) {
        ps.setObject(1, sourceId);
        ps.setString(2, sourceCode);
        ps.setString(3, sourceName);
        ps.setString(4, triggerType);
        ps.setString(5, status);
        ps.setTimestamp(6, Timestamp.valueOf(startedAt));
        ps.executeUpdate();
        try (var keys = ps.getGeneratedKeys()) {
          keys.next();
          long id = keys.getLong(1);
          return new CrawlJob(id, sourceId, sourceCode, sourceName, triggerType, status,
              startedAt, null, 0, 0, 0, 0, 0, 0, 0, 0, 100.0, "");
        }
      }
    });
  }

  /**
   * 推进任务状态机字段（如 {@code QUEUED} → {@code RUNNING}）。
   */
  public void updateStatus(long jobId, String status) {
    db.transaction(conn -> {
      try (var ps = Database.prepare(conn, "UPDATE crawl_job SET status = ? WHERE id = ?", status, jobId)) {
        ps.executeUpdate();
      }
      return null;
    });
  }

  /**
   * 采集任务到达终态后一次性回写结束时间、总耗时、304/新增/更新/归并/失败计数、健康分与截断摘要。
   */
  public void complete(CrawlJob job) {
    db.transaction(conn -> {
      try (var ps = Database.prepare(conn, """
          UPDATE crawl_job
          SET status = ?, finished_at = ?, duration_ms = ?, fetched_pages = ?, skipped_304 = ?,
              new_articles = ?, updated_articles = ?, merged_duplicates = ?, skipped_existing = ?,
              failed_items = ?, health_score = ?, summary = ?
          WHERE id = ?
          """,
          job.status(),
          job.finishedAt() == null ? null : Timestamp.valueOf(job.finishedAt()),
          job.durationMs(),
          job.fetchedPages(),
          job.skipped304(),
          job.newArticles(),
          job.updatedArticles(),
          job.mergedDuplicates(),
          job.skippedExisting(),
          job.failedItems(),
          job.healthScore(),
          // 防御性截断至 1000 字符，避免异常堆栈或长摘要超出 VARCHAR(1024) 列上限导致回写失败
          truncate(job.summary(), 1000),
          job.id())) {
        ps.executeUpdate();
      }
      return null;
    });
  }

  /**
   * 按主键查询单条采集任务详情。
   */
  public Optional<CrawlJob> findById(long id) {
    return db.read(conn -> {
      try (var ps = Database.prepare(conn, "SELECT * FROM crawl_job WHERE id = ?", id);
           var rs = ps.executeQuery()) {
        return rs.next() ? Optional.of(mapJob(rs)) : Optional.empty();
      }
    });
  }

  /**
   * 按主键倒序查询近期 N 条采集任务（{@code limit} 下限钳制为 1）。
   */
  public List<CrawlJob> recentJobs(int limit) {
    return db.read(conn -> {
      List<CrawlJob> out = new ArrayList<>();
      try (var ps = Database.prepare(conn, "SELECT * FROM crawl_job ORDER BY id DESC LIMIT ?", Math.max(1, limit));
           var rs = ps.executeQuery()) {
        while (rs.next()) out.add(mapJob(rs));
      }
      return out;
    });
  }

  /**
   * 追加细粒度阶段审计日志（系统级运维事件 {@code jobId} 可空，{@code sourceCode} 缺省回退 {@code "SYSTEM"}）。
   */
  public void appendLog(Long jobId, String sourceCode, String level, String stage,
      String targetUrl, String message, LocalDateTime createdAt) {
    db.transaction(conn -> {
      // 对 targetUrl 与 message 截断至 1000 字符，避免超长外链或异常堆栈溢出 VARCHAR(1024)
      try (var ps = Database.prepare(conn, """
          INSERT INTO crawl_log (job_id, source_code, level, stage, target_url, message, created_at)
          VALUES (?, ?, ?, ?, ?, ?, ?)
          """,
          jobId,
          sourceCode == null ? "SYSTEM" : sourceCode,
          level,
          stage,
          truncate(targetUrl, 1000),
          truncate(message, 1000),
          Timestamp.valueOf(createdAt))) {
        ps.executeUpdate();
      }
      return null;
    });
  }

  /**
   * 倒序查询近期全平台审计日志（{@code levelFilter} 空白或 {@code ALL} 时不过滤，其余转大写精确匹配）。
   */
  public List<CrawlLog> recentLogs(int limit, String levelFilter) {
    return db.read(conn -> {
      List<CrawlLog> out = new ArrayList<>();
      boolean hasLevel = levelFilter != null && !levelFilter.isBlank() && !"ALL".equalsIgnoreCase(levelFilter);
      String sql = hasLevel
          ? "SELECT * FROM crawl_log WHERE level = ? ORDER BY id DESC LIMIT ?"
          : "SELECT * FROM crawl_log ORDER BY id DESC LIMIT ?";
      try (var ps = hasLevel
          ? Database.prepare(conn, sql, levelFilter.toUpperCase(), Math.max(1, limit))
          : Database.prepare(conn, sql, Math.max(1, limit));
           var rs = ps.executeQuery()) {
        while (rs.next()) out.add(mapLog(rs));
      }
      return out;
    });
  }

  /**
   * 按发生先后正序（{@code id ASC}）查询单个任务的全生命周期阶段日志，便于复盘执行链路。
   */
  public List<CrawlLog> logsByJobId(long jobId, int limit) {
    return db.read(conn -> {
      List<CrawlLog> out = new ArrayList<>();
      try (var ps = Database.prepare(conn,
          "SELECT * FROM crawl_log WHERE job_id = ? ORDER BY id ASC LIMIT ?", jobId, Math.max(1, limit));
           var rs = ps.executeQuery()) {
        while (rs.next()) out.add(mapLog(rs));
      }
      return out;
    });
  }

  /**
   * 统计 {@code ROBOTS_GUARD} 与 {@code SSRF_GUARD} 守卫阶段产生的 {@code WARN}/{@code BLOCK} 累计合规拦截次数。
   */
  public long countComplianceBlocks() {
    return db.read(conn -> {
      try (var ps = conn.prepareStatement(
               "SELECT COUNT(*) FROM crawl_log WHERE stage IN ('ROBOTS_GUARD', 'SSRF_GUARD') AND level IN ('WARN', 'BLOCK')");
           var rs = ps.executeQuery()) {
        return rs.next() ? rs.getLong(1) : 0L;
      }
    });
  }

  /**
   * 历史采集任务全局聚合指标（{@code avgDurationMs} 仅统计已完成非零耗时任务）。
   */
  public record JobMetrics(long totalJobs, long totalFetchedPages, long total304,
      long totalNew, long totalMerged, long totalFailed, double avgDurationMs) {}

  /**
   * 一次性聚合 {@code crawl_job} 全表核心运维指标，供控制台大盘计算 304 省流率与吞吐趋势。
   */
  public JobMetrics aggregateMetrics() {
    return db.read(conn -> {
      // NULLIF(duration_ms, 0) 剔除尚未结束或零耗时占位任务，避免拉低真实平均耗时
      try (var ps = conn.prepareStatement("""
          SELECT COUNT(*),
                 COALESCE(SUM(fetched_pages), 0),
                 COALESCE(SUM(skipped_304), 0),
                 COALESCE(SUM(new_articles), 0),
                 COALESCE(SUM(merged_duplicates), 0),
                 COALESCE(SUM(failed_items), 0),
                 COALESCE(AVG(NULLIF(duration_ms, 0)), 0)
          FROM crawl_job
          """);
           var rs = ps.executeQuery()) {
        rs.next();
        return new JobMetrics(
            rs.getLong(1), rs.getLong(2), rs.getLong(3),
            rs.getLong(4), rs.getLong(5), rs.getLong(6), rs.getDouble(7));
      }
    });
  }

  /**
   * 映射 {@code crawl_job} 结果集行（兼容可空 {@code source_id} 与 {@code finished_at}）。
   */
  private CrawlJob mapJob(ResultSet rs) throws SQLException {
    Timestamp fin = rs.getTimestamp("finished_at");
    Object sid = rs.getObject("source_id");
    return new CrawlJob(
        rs.getLong("id"),
        sid == null ? null : ((Number) sid).longValue(),
        rs.getString("source_code"),
        rs.getString("source_name"),
        rs.getString("trigger_type"),
        rs.getString("status"),
        rs.getTimestamp("started_at").toLocalDateTime(),
        fin == null ? null : fin.toLocalDateTime(),
        rs.getLong("duration_ms"),
        rs.getInt("fetched_pages"),
        rs.getInt("skipped_304"),
        rs.getInt("new_articles"),
        rs.getInt("updated_articles"),
        rs.getInt("merged_duplicates"),
        rs.getInt("skipped_existing"),
        rs.getInt("failed_items"),
        rs.getDouble("health_score"),
        rs.getString("summary"));
  }

  /**
   * 映射 {@code crawl_log} 结果集行（兼容可空 {@code job_id}）。
   */
  private CrawlLog mapLog(ResultSet rs) throws SQLException {
    Object jid = rs.getObject("job_id");
    return new CrawlLog(
        rs.getLong("id"),
        jid == null ? null : ((Number) jid).longValue(),
        rs.getString("source_code"),
        rs.getString("level"),
        rs.getString("stage"),
        rs.getString("target_url"),
        rs.getString("message"),
        rs.getTimestamp("created_at").toLocalDateTime());
  }

  /** 安全截断超长字符串至列宽上限（允许 {@code null}）。 */
  private static String truncate(String s, int max) {
    if (s == null) return null;
    return s.length() <= max ? s : s.substring(0, max);
  }
}

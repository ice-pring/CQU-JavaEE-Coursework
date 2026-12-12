package cn.cqupulse.persistence;

import cn.cqupulse.domain.ArticleAttachment;
import cn.cqupulse.domain.ArticleSourceAlias;
import cn.cqupulse.domain.NewsArticle;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 校内新闻主表、附件、跨站去重溯源别名与收藏核心仓储（Repository 模式）。
 * 覆盖多级指纹查重（URL/SHA-256/归一化标题/SimHash）、单事务四步入库归并、主键游标无上限扫库（供 Lucene 全量重建）、
 * 动态参数化检索及 Parser Drift 解析器漂移监测。
 */
public final class ArticleRepository {
  /**
   * 单篇文章落库事务结果（{@code action} 为 {@code INSERTED}/{@code UPDATED}/{@code MERGED_DUPLICATE}/{@code SKIPPED_EXISTING}；
   * 跨站归并场景下 {@code articleId} 指向被归并的目标主文章）。
   */
  public record SaveOutcome(String action, long articleId, String detail) {}

  /**
   * 指纹查重轻量投影，仅载入 5 个比对列避免将 CLOB 正文加载入内存。
   */
  public record FingerprintCandidate(long id, String canonicalUrl, String normalizedTitle,
      String contentSha256, long simhash64) {}

  /**
   * 标准分页结果封装（{@code page} 与 {@code size} 均经边界钳制，空结果集亦保持 {@code totalPages >= 1}）。
   */
  public record PageResult(List<NewsArticle> items, long total, int page, int size, long totalPages) {}

  private final Database db;

  public ArticleRepository(Database db) {
    this.db = db;
  }

  /**
   * 抓取详情页前的快速 URL 存在性探测：通过 {@code UNION ALL ... LIMIT 1} 短路检查主表与跨站别名表。
   */
  public boolean existsCanonicalOrAlias(String canonicalUrl) {
    return db.read(conn -> {
      try (var ps = Database.prepare(conn,
          "SELECT 1 FROM news_article WHERE canonical_url = ? UNION ALL SELECT 1 FROM article_source_alias WHERE origin_url = ? LIMIT 1",
          canonicalUrl, canonicalUrl);
           var rs = ps.executeQuery()) {
        return rs.next();
      }
    });
  }

  /**
   * 拉取近期 N 篇轻量指纹投影，供采集管道在内存中计算 64 位 SimHash 海明距离识别跨站转载近重复。
   */
  public List<FingerprintCandidate> recentCandidates(int limit) {
    return db.read(conn -> {
      List<FingerprintCandidate> out = new ArrayList<>();
      try (var ps = Database.prepare(conn,
          "SELECT id, canonical_url, normalized_title, content_sha256, simhash_64 FROM news_article ORDER BY published_at DESC, id DESC LIMIT ?",
          limit);
           var rs = ps.executeQuery()) {
        while (rs.next()) {
          out.add(new FingerprintCandidate(
              rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5)));
        }
      }
      return out;
    });
  }

  /**
   * 全库索引级精确查重（不受近期窗口限制）：排除同 URL 自身后按 {@code content_sha256}
   * 或长度 ≥10 的 {@code normalized_title} 命中最早入库主文章。
   *
   * @param excludeUrl 当前待入库文章自身的规范化 URL（用于排除自匹配）
   */
  public Optional<FingerprintCandidate> findExactFingerprintMatch(
      String normalizedTitle, String contentSha256, String excludeUrl) {
    return db.read(conn -> {
      // 按 id ASC 优先归并到最早入库的权威主文章，命中 idx_article_sha256 / idx_article_norm_title 索引
      String sql = """
          SELECT id, canonical_url, normalized_title, content_sha256, simhash_64
          FROM news_article
          WHERE canonical_url <> ?
            AND (content_sha256 = ? OR (? <> '' AND normalized_title = ?))
          ORDER BY id ASC
          LIMIT 1
          """;
      // 长度 < 10 的泛化短标题（如“学术讲座通知”）不参与标题全等查重，规避跨事件误归并
      String safeTitle = (normalizedTitle != null && normalizedTitle.length() >= 10) ? normalizedTitle : "";
      String safeSha = contentSha256 == null ? "" : contentSha256;
      try (var ps = Database.prepare(conn, sql, excludeUrl == null ? "" : excludeUrl, safeSha, safeTitle, safeTitle);
           var rs = ps.executeQuery()) {
        if (rs.next()) {
          return Optional.of(new FingerprintCandidate(
              rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5)));
        }
        return Optional.empty();
      }
    });
  }

  /**
   * 按主键游标（Keyset Pagination：{@code id > afterId ORDER BY id ASC}）无上限分批读取全库文章，
   * 走主键聚簇索引避免 {@code OFFSET} 深分页退化，专用于 Apache Lucene 倒排索引全量重建。
   *
   * @param afterId 上批次最大主键 ID（首页传 {@code 0}）
   */
  public List<NewsArticle> findPageAfterId(long afterId, int limit) {
    return db.read(conn -> {
      List<NewsArticle> out = new ArrayList<>();
      String sql = """
          SELECT a.*,
                 (SELECT COUNT(*) FROM article_attachment att WHERE att.article_id = a.id) AS att_cnt,
                 (SELECT COUNT(*) FROM article_source_alias al WHERE al.article_id = a.id) AS alias_cnt
          FROM news_article a
          WHERE a.id > ?
          ORDER BY a.id ASC
          LIMIT ?
          """;
      try (var ps = Database.prepare(conn, sql, Math.max(0L, afterId), Math.max(1, limit));
           var rs = ps.executeQuery()) {
        while (rs.next()) out.add(mapArticle(rs));
      }
      return out;
    });
  }

  /**
   * 单事务四步原子持久化：同 URL 指纹未变跳过、正文变更原地更新并同步附件；已为跨站别名跳过；
   * 命中跨站重复写 {@code article_source_alias} 归并；否则插入全新主文章并写入附件。
   *
   * @param duplicateOfArticleId 命中跨站去重时指向被归并的主文章 ID，非重复传 {@code null}
   */
  public SaveOutcome saveOrMerge(NewsArticle draft, List<ArticleAttachment> attachments,
      Long duplicateOfArticleId, String matchReason, LocalDateTime now) {
    return db.transaction(conn -> {
      // 1. 若同 URL 已存在，检查正文指纹决定跳过还是增量更新
      try (var ps = Database.prepare(conn,
          "SELECT id, content_sha256 FROM news_article WHERE canonical_url = ?", draft.canonicalUrl());
           var rs = ps.executeQuery()) {
        if (rs.next()) {
          long existingId = rs.getLong(1);
          String oldSha = rs.getString(2);
          if (oldSha.equals(draft.contentSha256())) {
            return new SaveOutcome("SKIPPED_EXISTING", existingId, "URL与正文指纹未变化");
          }
          // COALESCE 保留已有封面图，避免重抓无图时覆盖原封面
          try (var up = Database.prepare(conn, """
              UPDATE news_article
              SET title = ?, normalized_title = ?, author = ?, summary = ?, clean_html = ?,
                  plain_text = ?, raw_html_sample = ?, cover_image_url = COALESCE(?, cover_image_url),
                  read_minutes = ?, event_time_text = ?, event_start_at = ?, event_location = ?,
                  event_speaker = ?, content_sha256 = ?, simhash_64 = ?, search_tokens = ?, updated_at = ?
              WHERE id = ?
              """,
              draft.title(), draft.normalizedTitle(), draft.author(), draft.summary(), draft.cleanHtml(),
              draft.plainText(), draft.rawHtmlSample(), draft.coverImageUrl(),
              draft.readMinutes(), draft.eventTimeText(),
              draft.eventStartAt() == null ? null : Timestamp.valueOf(draft.eventStartAt()),
              draft.eventLocation(), draft.eventSpeaker(), draft.contentSha256(), draft.simhash64(),
              draft.searchTokens(), Timestamp.valueOf(now), existingId)) {
            up.executeUpdate();
          }
          replaceAttachments(conn, existingId, attachments);
          return new SaveOutcome("UPDATED", existingId, "正文内容已更新");
        }
      }

      // 2. 若已登记为跨站别名，直接跳过
      try (var ps = Database.prepare(conn,
          "SELECT article_id FROM article_source_alias WHERE origin_url = ?", draft.canonicalUrl());
           var rs = ps.executeQuery()) {
        if (rs.next()) {
          return new SaveOutcome("SKIPPED_EXISTING", rs.getLong(1), "已归并的跨站来源");
        }
      }

      // 3. 若命中跨站重复指纹，写入 article_source_alias 溯源表实现多源合并
      if (duplicateOfArticleId != null) {
        try (var ins = Database.prepare(conn, """
            INSERT INTO article_source_alias
              (article_id, source_id, source_name, host, origin_url, origin_title, match_reason, detected_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """,
            duplicateOfArticleId, draft.sourceId(), draft.sourceName(), draft.host(),
            draft.canonicalUrl(), draft.title(), matchReason == null ? "SIMHASH" : matchReason,
            Timestamp.valueOf(now))) {
          ins.executeUpdate();
        }
        return new SaveOutcome("MERGED_DUPLICATE", duplicateOfArticleId, matchReason);
      }

      // 4. 插入全新文章
      long articleId;
      try (var ps = conn.prepareStatement("""
          INSERT INTO news_article (
            canonical_url, source_id, source_code, source_name, host, channel,
            title, normalized_title, author, published_at, summary, clean_html,
            plain_text, raw_html_sample, cover_image_url, read_minutes,
            event_time_text, event_start_at, event_location, event_speaker,
            content_sha256, simhash_64, search_tokens, created_at, updated_at
          ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
          """, Statement.RETURN_GENERATED_KEYS)) {
        ps.setString(1, draft.canonicalUrl());
        ps.setLong(2, draft.sourceId());
        ps.setString(3, draft.sourceCode());
        ps.setString(4, draft.sourceName());
        ps.setString(5, draft.host());
        ps.setString(6, draft.channel());
        ps.setString(7, draft.title());
        ps.setString(8, draft.normalizedTitle());
        ps.setString(9, draft.author());
        ps.setTimestamp(10, Timestamp.valueOf(draft.publishedAt()));
        ps.setString(11, draft.summary());
        ps.setString(12, draft.cleanHtml());
        ps.setString(13, draft.plainText());
        ps.setString(14, draft.rawHtmlSample());
        ps.setString(15, draft.coverImageUrl());
        ps.setInt(16, draft.readMinutes());
        ps.setString(17, draft.eventTimeText());
        ps.setTimestamp(18, draft.eventStartAt() == null ? null : Timestamp.valueOf(draft.eventStartAt()));
        ps.setString(19, draft.eventLocation());
        ps.setString(20, draft.eventSpeaker());
        ps.setString(21, draft.contentSha256());
        ps.setLong(22, draft.simhash64());
        ps.setString(23, draft.searchTokens());
        ps.setTimestamp(24, Timestamp.valueOf(now));
        ps.setTimestamp(25, Timestamp.valueOf(now));
        ps.executeUpdate();
        try (var keys = ps.getGeneratedKeys()) {
          keys.next();
          articleId = keys.getLong(1);
        }
      }
      replaceAttachments(conn, articleId, attachments);
      return new SaveOutcome("INSERTED", articleId, "新文章入库");
    });
  }

  /**
   * 在当前事务连接内先删后插原子同步指定文章的全部附件列表。
   */
  private void replaceAttachments(java.sql.Connection conn, long articleId,
      List<ArticleAttachment> attachments) throws SQLException {
    try (var del = Database.prepare(conn, "DELETE FROM article_attachment WHERE article_id = ?", articleId)) {
      del.executeUpdate();
    }
    if (attachments == null || attachments.isEmpty()) return;
    for (ArticleAttachment att : attachments) {
      try (var ins = Database.prepare(conn,
          "INSERT INTO article_attachment (article_id, file_name, file_url, file_ext) VALUES (?, ?, ?, ?)",
          articleId, att.fileName(), att.fileUrl(), att.fileExt())) {
        ins.executeUpdate();
      }
    }
  }

  /**
   * 多条件动态参数化分页检索（无关键词直查与 Lucene 降级共用）：支持 {@code LIKE ESCAPE '\'} 通配符转义、
   * 标题+10/摘要+4 的 SQL 相关度加权打分及 {@code latest/relevance/event/oldest/merged} 5 种排序。
   *
   * @param channel     频道筛选（{@code "全部"} 不限）
   * @param host        站点域名筛选（{@code "ALL"} 不限）
   * @param searchTerms 多词项 AND 逻辑匹配列表
   * @param page        越界时自动钳制在 {@code 1..totalPages}
   * @param size        服务端安全钳制在 {@code 1..100}
   */
  public PageResult query(String channel, String host, List<String> searchTerms,
      boolean onlyAttachments, boolean onlyEvents, boolean onlyBookmarked,
      String clientId, String sort, int page, int size) {
    int safeSize = Math.max(1, Math.min(100, size));
    return db.read(conn -> {
      StringBuilder where = new StringBuilder(" WHERE 1=1 ");
      List<Object> params = new ArrayList<>();
      if (channel != null && !channel.isBlank() && !"全部".equals(channel)) {
        where.append(" AND a.channel = ? ");
        params.add(channel);
      }
      if (host != null && !host.isBlank() && !"ALL".equalsIgnoreCase(host)) {
        where.append(" AND a.host = ? ");
        params.add(host);
      }
      if (onlyAttachments) {
        where.append(" AND EXISTS (SELECT 1 FROM article_attachment att WHERE att.article_id = a.id) ");
      }
      if (onlyEvents) {
        // 同时纳入未解析出具体时间的「学术预告」频道文章，避免漏掉讲座公告
        where.append(" AND (a.event_time_text IS NOT NULL OR a.channel = '学术预告') ");
      }
      if (onlyBookmarked && clientId != null && !clientId.isBlank()) {
        // 使用 EXISTS 过滤收藏，避免与主表 JOIN 产生重复行干扰 COUNT/分页
        where.append(" AND EXISTS (SELECT 1 FROM reader_bookmark b WHERE b.article_id = a.id AND b.client_id = ?) ");
        params.add(clientId);
      }
      if (searchTerms != null && !searchTerms.isEmpty()) {
        for (String term : searchTerms) {
          // 顺序敏感：必须先转义反斜杠本身，再转义 LIKE 通配符 % 和 _
          String escaped = term.toLowerCase()
              .replace("\\", "\\\\")
              .replace("%", "\\%")
              .replace("_", "\\_");
          String like = "%" + escaped + "%";
          where.append(" AND (LOWER(a.title) LIKE ? ESCAPE '\\' OR LOWER(a.plain_text) LIKE ? ESCAPE '\\' OR LOWER(a.search_tokens) LIKE ? ESCAPE '\\') ");
          params.add(like);
          params.add(like);
          params.add(like);
        }
      }

      long total;
      try (var countPs = Database.prepare(conn, "SELECT COUNT(*) FROM news_article a" + where, params.toArray());
           var rs = countPs.executeQuery()) {
        rs.next();
        total = rs.getLong(1);
      }

      long totalPages = Math.max(1, (total + safeSize - 1) / safeSize);
      int safePage = (int) Math.max(1, Math.min(totalPages, Math.max(1, page)));

      String normalizedSort = sort == null ? "latest" : sort.toLowerCase();
      boolean useRelevance = "relevance".equals(normalizedSort) && searchTerms != null && !searchTerms.isEmpty();
      StringBuilder scoreSql = new StringBuilder("0");
      List<Object> scoreParams = new ArrayList<>();
      if (useRelevance) {
        // 限制参与打分的词项上限为 6，保证动态 CASE 表达式的 SQL 编译开销可控
        int capped = Math.min(6, searchTerms.size());
        for (int i = 0; i < capped; i++) {
          String escaped = searchTerms.get(i).toLowerCase()
              .replace("\\", "\\\\")
              .replace("%", "\\%")
              .replace("_", "\\_");
          String like = "%" + escaped + "%";
          scoreSql.append(" + CASE WHEN LOWER(a.title) LIKE ? ESCAPE '\\' THEN 10 ELSE 0 END")
              .append(" + CASE WHEN LOWER(a.summary) LIKE ? ESCAPE '\\' THEN 4 ELSE 0 END");
          scoreParams.add(like);
          scoreParams.add(like);
        }
      }

      String orderBy = switch (normalizedSort) {
        case "relevance" -> useRelevance
            ? " ORDER BY rel_score DESC, a.published_at DESC, a.id DESC "
            : " ORDER BY a.published_at DESC, a.id DESC ";
        // 日程排序显式把 event_start_at IS NULL 的文章沉底，确保有明确活动时间的讲座排在最前
        case "event" -> " ORDER BY CASE WHEN a.event_start_at IS NULL THEN 1 ELSE 0 END, a.event_start_at DESC, a.published_at DESC ";
        case "oldest" -> " ORDER BY a.published_at ASC, a.id ASC ";
        case "merged" -> " ORDER BY alias_cnt DESC, a.published_at DESC, a.id DESC ";
        default -> " ORDER BY a.published_at DESC, a.id DESC ";
      };

      // 注意参数拼装顺序与 SELECT 语句中的 ? 占位符严格对应：rel_score 参数在前 → WHERE 参数 → LIMIT/OFFSET
      List<Object> pageParams = new ArrayList<>(scoreParams);
      pageParams.addAll(params);
      pageParams.add(safeSize);
      pageParams.add((safePage - 1) * safeSize);

      String select = "SELECT a.*, "
          + "(SELECT COUNT(*) FROM article_attachment att WHERE att.article_id = a.id) AS att_cnt, "
          + "(SELECT COUNT(*) FROM article_source_alias al WHERE al.article_id = a.id) AS alias_cnt, "
          + "(" + scoreSql + ") AS rel_score "
          + "FROM news_article a"
          + where + orderBy + " LIMIT ? OFFSET ?";

      List<NewsArticle> items = new ArrayList<>();
      try (var ps = Database.prepare(conn, select, pageParams.toArray());
           var rs = ps.executeQuery()) {
        while (rs.next()) items.add(mapArticle(rs));
      }
      return new PageResult(items, total, safePage, safeSize, totalPages);
    });
  }

  /**
   * 按主键查询单篇文章完整实体（含标量子查询聚合出的附件数与跨站别名数）。
   */
  public Optional<NewsArticle> findById(long id) {
    return db.read(conn -> {
      String sql = """
          SELECT a.*,
                 (SELECT COUNT(*) FROM article_attachment att WHERE att.article_id = a.id) AS att_cnt,
                 (SELECT COUNT(*) FROM article_source_alias al WHERE al.article_id = a.id) AS alias_cnt
          FROM news_article a WHERE a.id = ?
          """;
      try (var ps = Database.prepare(conn, sql, id);
           var rs = ps.executeQuery()) {
        return rs.next() ? Optional.of(mapArticle(rs)) : Optional.empty();
      }
    });
  }

  /**
   * 按入库正序查询指定文章的文档附件列表。
   */
  public List<ArticleAttachment> findAttachments(long articleId) {
    return db.read(conn -> {
      List<ArticleAttachment> out = new ArrayList<>();
      try (var ps = Database.prepare(conn,
          "SELECT id, article_id, file_name, file_url, file_ext FROM article_attachment WHERE article_id = ? ORDER BY id ASC",
          articleId);
           var rs = ps.executeQuery()) {
        while (rs.next()) {
          out.add(new ArticleAttachment(
              rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5)));
        }
      }
      return out;
    });
  }

  /**
   * 查询归并到指定主文章名下的跨站去重溯源别名列表。
   */
  public List<ArticleSourceAlias> findAliases(long articleId) {
    return db.read(conn -> {
      List<ArticleSourceAlias> out = new ArrayList<>();
      try (var ps = Database.prepare(conn,
          "SELECT * FROM article_source_alias WHERE article_id = ? ORDER BY id ASC", articleId);
           var rs = ps.executeQuery()) {
        while (rs.next()) {
          out.add(new ArticleSourceAlias(
              rs.getLong("id"), rs.getLong("article_id"), rs.getLong("source_id"),
              rs.getString("source_name"), rs.getString("host"), rs.getString("origin_url"),
              rs.getString("origin_title"), rs.getString("match_reason"),
              rs.getTimestamp("detected_at").toLocalDateTime()));
        }
      }
      return out;
    });
  }

  /**
   * 查询近期校园学术讲座与日程类文章（优先按 {@code event_start_at}、缺省回退 {@code published_at} 倒序）。
   */
  public List<NewsArticle> findUpcomingEvents(int limit) {
    return db.read(conn -> {
      List<NewsArticle> out = new ArrayList<>();
      String sql = """
          SELECT a.*,
                 (SELECT COUNT(*) FROM article_attachment att WHERE att.article_id = a.id) AS att_cnt,
                 (SELECT COUNT(*) FROM article_source_alias al WHERE al.article_id = a.id) AS alias_cnt
          FROM news_article a
          WHERE a.event_time_text IS NOT NULL OR a.channel = '学术预告'
          ORDER BY COALESCE(a.event_start_at, a.published_at) DESC, a.id DESC
          LIMIT ?
          """;
      try (var ps = Database.prepare(conn, sql, Math.max(1, limit));
           var rs = ps.executeQuery()) {
        while (rs.next()) out.add(mapArticle(rs));
      }
      return out;
    });
  }

  /**
   * 仅投影近期文章的 {@code search_tokens} 预分词列，供热词频次统计而免读正文 CLOB。
   */
  public List<String> recentSearchTokens(int limit) {
    return db.read(conn -> {
      List<String> out = new ArrayList<>();
      try (var ps = Database.prepare(conn,
          "SELECT search_tokens FROM news_article ORDER BY published_at DESC LIMIT ?", limit);
           var rs = ps.executeQuery()) {
        while (rs.next()) out.add(rs.getString(1));
      }
      return out;
    });
  }

  /**
   * 按业务频道聚合文章分布（按文章数降序）。
   */
  public Map<String, Long> countByChannel() {
    return db.read(conn -> {
      Map<String, Long> map = new LinkedHashMap<>();
      try (var ps = conn.prepareStatement(
               "SELECT channel, COUNT(*) AS cnt FROM news_article GROUP BY channel ORDER BY cnt DESC");
           var rs = ps.executeQuery()) {
        while (rs.next()) map.put(rs.getString(1), rs.getLong(2));
      }
      return map;
    });
  }

  /**
   * 按数据源编码聚合文章分布（按文章数降序）。
   */
  public Map<String, Long> countBySource() {
    return db.read(conn -> {
      Map<String, Long> map = new LinkedHashMap<>();
      try (var ps = conn.prepareStatement(
               "SELECT source_code, COUNT(*) AS cnt FROM news_article GROUP BY source_code ORDER BY cnt DESC");
           var rs = ps.executeQuery()) {
        while (rs.next()) map.put(rs.getString(1), rs.getLong(2));
      }
      return map;
    });
  }

  /**
   * 拉取近期 N 篇完整文章，供 {@code InsightsService} 计算发布趋势、热词云与相似文章推荐。
   */
  public List<NewsArticle> findRecentForAnalysis(int limit) {
    return db.read(conn -> {
      List<NewsArticle> out = new ArrayList<>();
      String sql = """
          SELECT a.*,
                 (SELECT COUNT(*) FROM article_attachment att WHERE att.article_id = a.id) AS att_cnt,
                 (SELECT COUNT(*) FROM article_source_alias al WHERE al.article_id = a.id) AS alias_cnt
          FROM news_article a
          ORDER BY a.published_at DESC, a.id DESC
          LIMIT ?
          """;
      try (var ps = Database.prepare(conn, sql, Math.max(1, limit));
           var rs = ps.executeQuery()) {
        while (rs.next()) out.add(mapArticle(rs));
      }
      return out;
    });
  }

  /**
   * 联表查询跨站去重归并典型案例，附带 16 位十六进制 SimHash 指纹与中文匹配算法标签。
   */
  public List<Map<String, Object>> findMergedShowcase(int limit) {
    return db.read(conn -> {
      List<Map<String, Object>> out = new ArrayList<>();
      String sql = """
          SELECT a.id, a.title, a.normalized_title, a.channel, a.source_name, a.canonical_url,
                 a.published_at, a.simhash_64,
                 al.source_name AS alias_source, al.origin_url, al.origin_title, al.match_reason, al.detected_at
          FROM article_source_alias al
          JOIN news_article a ON a.id = al.article_id
          ORDER BY a.published_at DESC, al.id DESC
          LIMIT ?
          """;
      try (var ps = Database.prepare(conn, sql, Math.max(1, limit));
           var rs = ps.executeQuery()) {
        while (rs.next()) {
          long simhash = rs.getLong("simhash_64");
          String reason = rs.getString("match_reason");
          String reasonLabel = switch (reason == null ? "" : reason) {
            case "TITLE_NORMALIZED_MATCH" -> "标题归一化一致";
            case "CONTENT_SHA256_MATCH" -> "正文 SHA-256 完全一致";
            default -> reason != null && reason.startsWith("SIMHASH") ? "64 位 SimHash 近重复" : "跨站指纹匹配";
          };
          Map<String, Object> row = new LinkedHashMap<>();
          row.put("articleId", rs.getLong("id"));
          row.put("title", rs.getString("title"));
          row.put("originTitle", rs.getString("origin_title"));
          row.put("channel", rs.getString("channel"));
          row.put("primarySource", rs.getString("source_name"));
          row.put("primaryUrl", rs.getString("canonical_url"));
          row.put("publishedAt", rs.getTimestamp("published_at").toLocalDateTime());
          row.put("aliasSource", rs.getString("alias_source"));
          row.put("aliasUrl", rs.getString("origin_url"));
          row.put("matchReason", reason);
          row.put("matchReasonLabel", reasonLabel);
          // 64 位 SimHash 统一格式化为 16 位十六进制，便于看板直接对比指纹位数
          row.put("simhashHex", String.format("0x%016X", simhash));
          row.put("detectedAt", rs.getTimestamp("detected_at").toLocalDateTime());
          out.add(row);
        }
      }
      return out;
    });
  }

  /**
   * 站点解析器漂移监测（Parser Drift）：按源条件聚合标题/日期/真实作者/正文/图文 5 项提取率；
   * 核心三要素同时满足 {@code title≥95% && date≥95% && body≥85%} 判为 {@code HEALTHY}，否则 {@code DRIFT_WARN}。
   */
  public List<Map<String, Object>> sourceFieldCompleteness() {
    return db.read(conn -> {
      List<Map<String, Object>> out = new ArrayList<>();
      // author 剔除默认站点占位名以衡量真实供稿单位提取率；正文按纯文本 ≥40 字、标题按 ≥4 字计有效
      String sql = """
          SELECT source_code,
                 MAX(source_name) AS source_name,
                 COUNT(*) AS total,
                 SUM(CASE WHEN LENGTH(TRIM(COALESCE(title, ''))) >= 4 THEN 1 ELSE 0 END) AS ok_title,
                 SUM(CASE WHEN published_at IS NOT NULL THEN 1 ELSE 0 END) AS ok_date,
                 SUM(CASE WHEN LENGTH(TRIM(COALESCE(author, ''))) >= 2
                           AND author NOT IN ('重庆大学', '重庆大学新闻网', '重庆大学官网', '未知')
                      THEN 1 ELSE 0 END) AS ok_author,
                 SUM(CASE WHEN LENGTH(TRIM(COALESCE(plain_text, ''))) >= 40 THEN 1 ELSE 0 END) AS ok_body,
                 SUM(CASE WHEN clean_html LIKE '%<img%' THEN 1 ELSE 0 END) AS has_image
          FROM news_article
          GROUP BY source_code
          ORDER BY total DESC, source_code ASC
          """;
      try (var ps = conn.prepareStatement(sql);
           var rs = ps.executeQuery()) {
        while (rs.next()) {
          int total = rs.getInt("total");
          int titlePct = pct(rs.getInt("ok_title"), total);
          int datePct = pct(rs.getInt("ok_date"), total);
          int authorPct = pct(rs.getInt("ok_author"), total);
          int bodyPct = pct(rs.getInt("ok_body"), total);
          int imagePct = pct(rs.getInt("has_image"), total);
          // 标题、日期与正文三项为核心结构基线，任一跌破阈值即触发解析器漂移告警
          String driftStatus = (titlePct >= 95 && datePct >= 95 && bodyPct >= 85) ? "HEALTHY" : "DRIFT_WARN";
          Map<String, Object> row = new LinkedHashMap<>();
          row.put("sourceCode", rs.getString("source_code"));
          row.put("sourceName", rs.getString("source_name"));
          row.put("articles", total);
          row.put("titlePct", titlePct);
          row.put("datePct", datePct);
          row.put("authorPct", authorPct);
          row.put("bodyPct", bodyPct);
          row.put("imagePct", imagePct);
          row.put("status", driftStatus);
          out.add(row);
        }
      }
      return out;
    });
  }

  /** 计算四舍五入整数百分比（分母 ≤ 0 时安全返回 0）。 */
  private static int pct(int part, int total) {
    if (total <= 0) return 0;
    return (int) Math.round(part * 100.0 / total);
  }

  /** @return 全库去重后的主文章总数（{@code news_article} 行数） */
  public long totalArticles() {
    return db.read(conn -> {
      try (var ps = conn.prepareStatement("SELECT COUNT(*) FROM news_article");
           var rs = ps.executeQuery()) {
        return rs.next() ? rs.getLong(1) : 0L;
      }
    });
  }

  /** @return 累计跨站去重归并的别名总数（{@code article_source_alias} 行数） */
  public long totalMergedAliases() {
    return db.read(conn -> {
      try (var ps = conn.prepareStatement("SELECT COUNT(*) FROM article_source_alias");
           var rs = ps.executeQuery()) {
        return rs.next() ? rs.getLong(1) : 0L;
      }
    });
  }

  /** @return 累计提取并关联的官方文档附件总数（{@code article_attachment} 行数） */
  public long totalAttachments() {
    return db.read(conn -> {
      try (var ps = conn.prepareStatement("SELECT COUNT(*) FROM article_attachment");
           var rs = ps.executeQuery()) {
        return rs.next() ? rs.getLong(1) : 0L;
      }
    });
  }

  /**
   * 事务内原子切换文章收藏状态：已收藏则删除返回 {@code false}，否则写入返回 {@code true}。
   */
  public boolean toggleBookmark(String clientId, long articleId, LocalDateTime now) {
    return db.transaction(conn -> {
      try (var ps = Database.prepare(conn,
          "SELECT id FROM reader_bookmark WHERE client_id = ? AND article_id = ?", clientId, articleId);
           var rs = ps.executeQuery()) {
        if (rs.next()) {
          try (var del = Database.prepare(conn, "DELETE FROM reader_bookmark WHERE id = ?", rs.getLong(1))) {
            del.executeUpdate();
          }
          return false;
        }
      }
      try (var ins = Database.prepare(conn,
          "INSERT INTO reader_bookmark (client_id, article_id, created_at) VALUES (?, ?, ?)",
          clientId, articleId, Timestamp.valueOf(now))) {
        ins.executeUpdate();
      }
      return true;
    });
  }

  /**
   * 查询指定收藏归属键名下的全部已收藏文章主键集合（空白键直接返回空列表不访问数据库）。
   */
  public List<Long> bookmarkedIds(String clientId) {
    if (clientId == null || clientId.isBlank()) return List.of();
    return db.read(conn -> {
      List<Long> out = new ArrayList<>();
      try (var ps = Database.prepare(conn,
          "SELECT article_id FROM reader_bookmark WHERE client_id = ?", clientId);
           var rs = ps.executeQuery()) {
        while (rs.next()) out.add(rs.getLong(1));
      }
      return out;
    });
  }

  /**
   * 将包含 {@code att_cnt} 与 {@code alias_cnt} 聚合列的结果集行映射为 {@link NewsArticle}。
   */
  private NewsArticle mapArticle(ResultSet rs) throws SQLException {
    Timestamp evTs = rs.getTimestamp("event_start_at");
    return new NewsArticle(
        rs.getLong("id"),
        rs.getString("canonical_url"),
        rs.getLong("source_id"),
        rs.getString("source_code"),
        rs.getString("source_name"),
        rs.getString("host"),
        rs.getString("channel"),
        rs.getString("title"),
        rs.getString("normalized_title"),
        rs.getString("author"),
        rs.getTimestamp("published_at").toLocalDateTime(),
        rs.getString("summary"),
        rs.getString("clean_html"),
        rs.getString("plain_text"),
        rs.getString("raw_html_sample"),
        rs.getString("cover_image_url"),
        rs.getInt("read_minutes"),
        rs.getString("event_time_text"),
        evTs == null ? null : evTs.toLocalDateTime(),
        rs.getString("event_location"),
        rs.getString("event_speaker"),
        rs.getString("content_sha256"),
        rs.getLong("simhash_64"),
        rs.getString("search_tokens"),
        rs.getInt("att_cnt"),
        rs.getInt("alias_cnt"),
        rs.getTimestamp("created_at").toLocalDateTime(),
        rs.getTimestamp("updated_at").toLocalDateTime());
  }
}

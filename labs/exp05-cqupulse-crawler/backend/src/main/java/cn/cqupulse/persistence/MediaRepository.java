package cn.cqupulse.persistence;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 本地防盗链图片内容寻址缓存元信息仓储（对应 {@code media_asset} 表）。
 * 以 64 位 SHA-256 摘要为主键实现跨文章存储去重，支持按 {@code origin_url} 反查跳过重复拉取，
 * 配合 {@code ImageCacheProcessor} 与 {@code /api/media/{sha256}} 规避校内站点 Referer 防盗链。
 */
public final class MediaRepository {
  /** 缓存媒体元数据（{@code sha256} 同时作数据库主键与本地文件名主干，{@code fileExt} 不含点号）。 */
  public record MediaMeta(String sha256, String originUrl, String contentType, String fileExt, long byteSize) {}

  private final Database db;

  public MediaRepository(Database db) {
    this.db = db;
  }

  /**
   * 按 64 位 SHA-256 主键查询元数据，供 {@code NewsController#media} 定位磁盘文件并设置 MIME。
   */
  public Optional<MediaMeta> findByHash(String sha256) {
    return db.read(conn -> {
      try (var ps = Database.prepare(conn,
          "SELECT sha256, origin_url, content_type, file_ext, byte_size FROM media_asset WHERE sha256 = ?", sha256);
           var rs = ps.executeQuery()) {
        if (!rs.next()) return Optional.empty();
        return Optional.of(new MediaMeta(
            rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5)));
      }
    });
  }

  /**
   * 按原始远程 URL 反查已缓存媒体，清洗阶段命中即可跳过对校内站点的重复 HTTP 拉取。
   */
  public Optional<MediaMeta> findByOriginUrl(String originUrl) {
    return db.read(conn -> {
      try (var ps = Database.prepare(conn,
          "SELECT sha256, origin_url, content_type, file_ext, byte_size FROM media_asset WHERE origin_url = ? LIMIT 1",
          originUrl);
           var rs = ps.executeQuery()) {
        if (!rs.next()) return Optional.empty();
        return Optional.of(new MediaMeta(
            rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5)));
      }
    });
  }

  /** 事务内按 SHA-256 幂等登记媒体元数据，实现跨 URL 内容级去重。 */
  public void saveIfAbsent(MediaMeta meta, LocalDateTime now) {
    db.transaction(conn -> {
      // 主键查重：不同 URL 指向同一图片字节流时仅保留一条内容寻址记录
      try (var check = Database.prepare(conn, "SELECT 1 FROM media_asset WHERE sha256 = ?", meta.sha256());
           var rs = check.executeQuery()) {
        if (rs.next()) return null;
      }
      try (var ins = Database.prepare(conn, """
          INSERT INTO media_asset (sha256, origin_url, content_type, file_ext, byte_size, created_at)
          VALUES (?, ?, ?, ?, ?, ?)
          """, meta.sha256(), meta.originUrl(), meta.contentType(), meta.fileExt(), meta.byteSize(),
          Timestamp.valueOf(now))) {
        ins.executeUpdate();
      }
      return null;
    });
  }

  /** 统计本地缓存的图片资产总数。 */
  public long countAssets() {
    return db.read(conn -> {
      try (var ps = conn.prepareStatement("SELECT COUNT(*) FROM media_asset");
           var rs = ps.executeQuery()) {
        return rs.next() ? rs.getLong(1) : 0L;
      }
    });
  }
}

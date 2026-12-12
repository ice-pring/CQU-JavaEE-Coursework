package campusloop.application;

import campusloop.authorization.AccessControl;
import campusloop.authorization.AccessSubject;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.Database;
import campusloop.persistence.Sql;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// 商品级浏览偏好只属于当前账号，恢复操作保留原商品及收藏关系。
public final class ListingPreferences {
  private final Database database;
  private final Clock clock;

  public ListingPreferences(Database database, Clock clock) {
    this.database = database;
    this.clock = clock;
  }

  // 隐藏操作只接受当前用户可见的他人商品；恢复则只删除自己的隐藏关系。
  public void change(AccessSubject subject, long listingId, boolean hidden) {
    database.transaction(
        c -> {
          AccessControl.personal(c, subject);
          if (!hidden) {
            Sql.update(
                c,
                "DELETE FROM listing_hidden WHERE user_id=? AND listing_id=?",
                subject.userId(),
                listingId);
            return null;
          }
          var listing = CatalogRepository.get(c, listingId, false);
          if (!AccessControl.listingVisible(c, subject, listing))
            throw new BusinessException(404, "这件商品暂时找不到了。");
          if (listing.sellerId() == subject.userId())
            throw new BusinessException(422, "自己的商品可在我的发布中管理。");
          Sql.update(
              c,
              "MERGE INTO listing_hidden(user_id,listing_id,title_snapshot,hidden_at)"
                  + " KEY(user_id,listing_id) VALUES(?,?,?,?)",
              subject.userId(),
              listingId,
              listing.title(),
              LocalDateTime.now(clock));
          return null;
        });
  }

  // 隐藏清单保留恢复入口，分页查询只查看当前账号的数据。
  public Map<String, Object> page(AccessSubject subject, int requestedPage) {
    return database.snapshot(
        c -> {
          AccessControl.personal(c, subject);
          long total;
          // 软删除商品不再出现在可恢复清单中，但保留其关联记录供历史数据使用。
          try (var statement =
                  Sql.prepare(
                      c,
                      "SELECT COUNT(*) FROM listing_hidden h JOIN listing l ON l.id=h.listing_id"
                          + " WHERE h.user_id=? AND l.status<>'DELETED'",
                      subject.userId());
              var rows = statement.executeQuery()) {
            rows.next();
            total = rows.getLong(1);
          }
          // 空清单仍报告一页；超出末页的请求收敛到最后一页。
          long pageCount = Math.max(1, (total + 19) / 20);
          int page = (int) Math.min(requestedPage, pageCount);
          List<Map<String, Object>> items = new ArrayList<>();
          // 使用隐藏时的公开标题快照，避免商品撤回重编后泄露新的待审内容。
          try (var statement =
                  Sql.prepare(
                      c,
                      "SELECT h.listing_id,h.title_snapshot,h.hidden_at FROM listing_hidden h"
                          + " JOIN listing l ON l.id=h.listing_id WHERE h.user_id=?"
                          + " AND l.status<>'DELETED' ORDER BY h.hidden_at DESC,h.listing_id DESC LIMIT 20 OFFSET ?",
                      subject.userId(),
                      (page - 1) * 20);
              var rows = statement.executeQuery()) {
            while (rows.next())
              items.add(
                  Map.of(
                      "id",
                      rows.getLong(1),
                      "title",
                      rows.getString(2),
                      "time",
                      rows.getTimestamp(3)
                          .toLocalDateTime()
                          .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))));
          }
          return Map.of(
              "items", List.copyOf(items), "total", total, "page", page, "pageCount", pageCount);
        });
  }
}

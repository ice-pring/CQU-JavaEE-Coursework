package campusloop.persistence;

import campusloop.application.GalleryUpdate;
import java.sql.*;
import java.util.*;

// 图集与业务共用连接；封面作为旧数据和直接构造测试记录的兼容来源。
public final class GalleryStore {
  private GalleryStore() {}

  public static List<String> listing(Connection c, long id, String cover) throws SQLException {
    return read(c, "listing_photo", "listing_id", id, cover);
  }

  // 订单详情按下单时的展示顺序读取历史图集。
  public static List<String> order(Connection c, long id, String cover) throws SQLException {
    return read(c, "order_photo", "order_id", id, cover);
  }

  private static List<String> read(Connection c, String table, String key, long id, String cover)
      throws SQLException {
    List<String> result = new ArrayList<>();
    try (var statement =
            Sql.prepare(
                c,
                "SELECT image_path FROM " + table + " WHERE " + key + "=? ORDER BY position",
                id);
        var rows = statement.executeQuery()) {
      while (rows.next()) result.add(rows.getString(1));
    }
    return result.isEmpty() ? List.of(cover) : List.copyOf(result);
  }

  public static void replace(Connection c, long id, List<String> images) throws SQLException {
    List<String> checked = GalleryUpdate.validate(images);
    Sql.update(c, "DELETE FROM listing_photo WHERE listing_id=?", id);
    for (int index = 0; index < checked.size(); index++)
      Sql.update(c, "INSERT INTO listing_photo VALUES(?,?,?)", id, index, checked.get(index));
  }

  // 下单时复制照片顺序；订单读取自己的图集，商品编辑只更新当前发布内容。
  public static void snapshot(Connection c, long order, long listing, String cover)
      throws SQLException {
    List<String> images = listing(c, listing, cover);
    for (int index = 0; index < images.size(); index++)
      Sql.update(c, "INSERT INTO order_photo VALUES(?,?,?)", order, index, images.get(index));
  }
}

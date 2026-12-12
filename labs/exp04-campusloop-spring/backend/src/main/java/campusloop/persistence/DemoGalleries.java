package campusloop.persistence;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

// 演示素材只补入一次；核对原始单图封面，保留已定制的图集与型号。
final class DemoGalleries {
  private record Sample(long id, long seller, String cover, String model, List<String> details) {}

  private static final List<Sample> SAMPLES =
      List.of(
          new Sample(
              1, 2, "camera", "Sony α7 II", List.of("camera-body-detail", "camera-lens-detail")),
          new Sample(2, 3, "headphones", "", List.of("headphones-detail")),
          new Sample(7, 2, "keyboard", "Apple Wireless Keyboard", List.of("keyboard-detail")),
          new Sample(902, 3, "headphones", "", List.of("headphones-detail")));

  private DemoGalleries() {}

  static void initialize(Database database, Clock clock) {
    database.governance(
        c -> {
          try (var statement =
                  Sql.prepare(
                      c,
                      "SELECT code FROM app_migration WHERE code='m3-product-gallery-showcase-v2'");
              var rows = statement.executeQuery()) {
            if (rows.next()) return null;
          }
          for (var sample : SAMPLES) {
            String cover = "assets/images/" + sample.cover() + ".jpg";
            int contentVersion;
            try (var statement =
                    Sql.prepare(
                        c,
                        "SELECT content_version FROM listing WHERE id=? AND seller_id=? AND"
                            + " image_path=? AND status IN ('AVAILABLE','PENDING_REVIEW')",
                        sample.id(),
                        sample.seller(),
                        cover);
                var rows = statement.executeQuery()) {
              if (!rows.next()) continue;
              contentVersion = rows.getInt("content_version");
            }
            if (!GalleryStore.listing(c, sample.id(), cover).equals(List.of(cover))) continue;
            var images = new java.util.ArrayList<String>();
            images.add(cover);
            sample.details().forEach(name -> images.add("assets/images/" + name + ".png"));
            GalleryStore.replace(c, sample.id(), images);
            // 原始预置资料完整形成为版本1；旧库已编辑的记录补图时推进版本，旧页面需重新核对。
            int revision = contentVersion > 1 ? 1 : 0;
            Sql.update(
                c,
                "UPDATE listing SET model=CASE WHEN model='' THEN ? ELSE model END,"
                    + " content_version=content_version+?,row_version=row_version+? WHERE id=?",
                sample.model(),
                revision,
                revision,
                sample.id());
          }
          Sql.update(
              c,
              "INSERT INTO app_migration VALUES('m3-product-gallery-showcase-v2',?)",
              LocalDateTime.now(clock));
          return null;
        });
  }
}

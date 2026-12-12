package campusloop;

import static org.junit.jupiter.api.Assertions.*;

import campusloop.application.BusinessException;
import campusloop.application.CatalogQuery;
import campusloop.application.ListingDraft;
import campusloop.application.ListingService;
import campusloop.application.OrderService;
import campusloop.authorization.AccessSubject;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.Database;
import campusloop.persistence.GalleryStore;
import campusloop.persistence.OrderRepository;
import campusloop.persistence.SeedData;
import campusloop.persistence.Sql;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// 型号覆盖发布、编辑、检索、交易快照和演示资料升级的完整内容链路。
final class ProductMetadataIntegrationTest {
  @TempDir static Path directory;
  private static Database database;
  private static CatalogRepository catalog;
  private static ListingService listings;

  @BeforeAll
  static void prepare() throws Exception {
    database = new Database(directory.resolve("metadata"));
    SeedData.initialize(database, Clock.systemUTC(), true);
    catalog = new CatalogRepository(database);
    listings = new ListingService(database, Clock.systemUTC());
  }

  @AfterAll
  static void close() {
    database.close();
  }

  private static ListingDraft draft(String title, String model) {
    return new ListingDraft(
        title,
        "digital",
        "虎溪校区",
        "图书馆南门",
        new BigDecimal("100"),
        "良好",
        "同学可在交接时检查商品与配件。",
        "机身底部有轻微划痕，已在描述中说明。",
        "BOTH",
        model);
  }

  private static long published(String title, String model) {
    return listings.publish(2, draft(title, model), "assets/images/camera.jpg");
  }

  private static void approve(long id) {
    var item = catalog.get(id);
    listings.review(5, id, item.rowVersion(), item.contentVersion(), "approve", "");
  }

  @Test
  void optionalModelSupportsBoundaryAndRejectsMultilineOrOversize() {
    assertEquals("", draft("型号可选", null).model());
    assertEquals("", draft("型号可选", "　 ").model());
    assertEquals(60, draft("型号边界", "A".repeat(60)).model().length());
    for (String invalid : List.of("A".repeat(61), "第一行\n第二行", "型\r号", "系列\t型号")) {
      var error = assertThrows(BusinessException.class, () -> draft("型号边界", invalid));
      assertEquals(422, error.getStatus());
    }
  }

  @Test
  void modelAndActualWearSurvivePublishAndEditWithContentVersion() {
    long id = published("型号内容链路", "  Sony α7  ");
    assertEquals("Sony α7", catalog.get(id).model());
    assertEquals("机身底部有轻微划痕", catalog.get(id).getWearSummary());
    listings.withdraw(2, id, catalog.get(id).rowVersion());
    listings.resubmit(2, id, catalog.get(id).rowVersion(), draft("型号内容链路", "Sony α7 II"), null);
    assertEquals("Sony α7 II", catalog.get(id).model());
    assertEquals(2, catalog.get(id).contentVersion());
    assertEquals("PENDING_REVIEW", catalog.get(id).status());
  }

  @Test
  void exactModelSearchRanksBeforePartialTitleAndNormalizesWidths() {
    long exact = published("型号搜索测试设备", "ＭＸ１２３");
    long title = published("MX123配件", "");
    approve(exact);
    approve(title);
    var query = new CatalogQuery("mx123", "", "", null, "", "relevance", 1, false, false, "");
    assertEquals(
        List.of(exact, title),
        catalog.find(query, AccessSubject.assigned(1)).stream().map(item -> item.id()).toList());
    assertEquals(2, catalog.count(query, 1));
  }

  @Test
  void orderSnapshotsModelAlongsideOtherContentAndKeepsItAfterLaterEdits() {
    long id = published("型号快照测试设备", "Snap-A123");
    approve(id);
    long order =
        new OrderService(database, Clock.systemUTC())
            .create(1, id, 1, UUID.randomUUID().toString());
    database.transaction(c -> Sql.update(c, "UPDATE listing SET model='Snap-B456' WHERE id=?", id));
    assertEquals("Snap-A123", database.read(c -> OrderRepository.get(c, order, false)).model());
    assertEquals("Snap-B456", catalog.get(id).model());
  }

  @Test
  void repeatedDemoInitializationKeepsEditedGalleryAndModel() throws Exception {
    var custom = List.of("assets/images/camera.jpg", "assets/images/books.jpg");
    database.transaction(
        c -> {
          GalleryStore.replace(c, 1, custom);
          Sql.update(c, "UPDATE listing SET model='本人更新的型号' WHERE id=1");
          return null;
        });
    SeedData.initialize(database, Clock.systemUTC(), true);
    assertEquals(custom, catalog.detail(1, AccessSubject.assigned(1)).images());
    assertEquals("本人更新的型号", catalog.get(1).model());
  }

  @Test
  void firstDemoUpgradeSkipsContentThatAlreadyHasUserEdits() throws Exception {
    var custom = List.of("assets/images/headphones.jpg", "assets/images/books.jpg");
    database.transaction(
        c -> {
          Sql.update(c, "DELETE FROM app_migration WHERE code='m3-product-gallery-showcase-v2'");
          Sql.update(c, "UPDATE listing SET content_version=2,model='本人编辑' WHERE id=2");
          GalleryStore.replace(c, 2, custom);
          return null;
        });
    SeedData.initialize(database, Clock.systemUTC(), true);
    assertEquals(custom, catalog.detail(2, AccessSubject.assigned(1)).images());
    assertEquals("本人编辑", catalog.get(2).model());
  }

  @Test
  void legacySingleCoverReceivesDetailsWhileKeepingEditedTextAndModel() throws Exception {
    database.transaction(
        c -> {
          Sql.update(c, "DELETE FROM app_migration WHERE code='m3-product-gallery-showcase-v2'");
          Sql.update(
              c,
              "UPDATE listing SET content_version=2,title='本人修改的相机',"
                  + "description='本人保留的完整说明',model='本人填写的型号' WHERE id=1");
          GalleryStore.replace(c, 1, List.of("assets/images/camera.jpg"));
          return null;
        });
    SeedData.initialize(database, Clock.systemUTC(), true);
    assertEquals(3, catalog.detail(1, AccessSubject.assigned(1)).images().size());
    assertEquals("本人修改的相机", catalog.get(1).title());
    assertEquals("本人保留的完整说明", catalog.get(1).description());
    assertEquals("本人填写的型号", catalog.get(1).model());
    assertEquals(3, catalog.get(1).contentVersion());
    SeedData.initialize(database, Clock.systemUTC(), true);
    assertEquals(3, catalog.get(1).contentVersion());
  }
}

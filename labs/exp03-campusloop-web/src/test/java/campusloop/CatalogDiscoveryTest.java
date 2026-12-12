package campusloop;

import static org.junit.jupiter.api.Assertions.*;

import campusloop.application.BusinessException;
import campusloop.application.CatalogQuery;
import campusloop.application.ListingPreferences;
import campusloop.authorization.AccessSubject;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.Database;
import campusloop.persistence.SeedData;
import campusloop.persistence.Sql;
import java.nio.file.Path;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// 独立数据库覆盖本人排除、分页数量、双方式筛选和空结果边界。
final class CatalogDiscoveryTest {
  @TempDir Path directory;
  private Database database;
  private CatalogRepository catalog;

  @BeforeEach
  void prepare() throws Exception {
    database = new Database(directory.resolve("catalog"));
    SeedData.initialize(database, Clock.systemUTC(), true);
    catalog = new CatalogRepository(database);
  }

  @AfterEach
  void close() {
    database.close();
  }

  private long listing(long seller, String title, String mode, String status) {
    return database.transaction(
        c ->
            Sql.insert(
                c,
                "INSERT INTO"
                    + " listing(title,category,campus,pickup_point,price,original_price,condition_grade,defects,description,image_path,seller_id,status,published_at,delivery_modes)"
                    + " SELECT"
                    + " ?,'books',campus,pickup_point,10,10,'良好','',description,image_path,?,?,published_at,?"
                    + " FROM listing WHERE id=1",
                title,
                seller,
                status,
                mode));
  }

  private static CatalogQuery query(String word, String sort, int page, String delivery) {
    return new CatalogQuery(word, "", "", null, "", sort, page, false, false, delivery);
  }

  @Test
  void cameraAliasesMatchTitlesAndDescriptionsAndKeepOriginalQuery() {
    long longName = listing(2, "胶片照相机", "BOTH", "AVAILABLE");
    long descriptionOnly = listing(3, "摄影入门套装", "BOTH", "AVAILABLE");
    database.transaction(
        c ->
            Sql.update(
                c, "UPDATE listing SET description='胶片照相机与镜头，可现场检查。' WHERE id=?", descriptionOnly));
    var actor = AccessSubject.assigned(1);
    for (String word : List.of("相机", "照相机", "  照相机  ")) {
      var selected = query(word, "latest", 1, "");
      var result = catalog.page(selected, actor, false);
      assertEquals(
          Set.of(1L, longName, descriptionOnly),
          new HashSet<>(result.items().stream().map(item -> item.id()).toList()));
      assertEquals(3, result.total());
      assertEquals(word.trim(), selected.keyword());
    }
    assertEquals("胶片照相机", catalog.get(longName).title());
    assertEquals("摄影入门套装", catalog.get(descriptionOnly).title());
    assertEquals(
        Set.of(longName, descriptionOnly),
        new HashSet<>(
            catalog.find(query("胶片相机", "latest", 1, ""), actor).stream()
                .map(item -> item.id())
                .toList()));
  }

  @Test
  void cameraAliasesKeepCompoundPhraseAndLiteralCharacters() {
    assertEquals(1, catalog.count(query("微单照相机", "latest", 1, ""), 1));
    long film = listing(2, "胶片照相机", "BOTH", "AVAILABLE");
    assertEquals(
        List.of(film),
        catalog.find(query("胶片相机", "latest", 1, ""), 1).stream().map(item -> item.id()).toList());
    assertEquals(0, catalog.count(query("水下照相机", "latest", 1, ""), 1));
    long exact = listing(2, "特价照相机50%_! Kit", "BOTH", "AVAILABLE");
    listing(2, "特价相机500Kit", "BOTH", "AVAILABLE");
    var result =
        catalog.page(query("照相机50%_! kIT", "latest", 1, ""), AccessSubject.assigned(1), false);
    assertEquals(List.of(exact), result.items().stream().map(item -> item.id()).toList());
    assertEquals(1, result.total());
    assertEquals(0, catalog.count(query("照相机' OR '1'='1", "latest", 1, ""), 1));
  }

  @Test
  void cameraAliasPaginationKeepsVisibilityAndPreferenceScope() {
    // 混合两种写法并跨页，检查同义检索与状态、隐藏偏好共同生效。
    database.transaction(
        c -> Sql.update(c, "UPDATE listing SET status='WITHDRAWN' WHERE status='AVAILABLE'"));
    Set<Long> expected = new HashSet<>();
    for (int index = 0; index < 15; index++)
      expected.add(listing(2, (index % 2 == 0 ? "照相机" : "相机") + index, "BOTH", "AVAILABLE"));
    long own = listing(1, "照相机·本人", "BOTH", "AVAILABLE");
    long hidden = listing(2, "照相机·隐藏", "BOTH", "AVAILABLE");
    new ListingPreferences(database, Clock.systemUTC())
        .change(AccessSubject.assigned(1), hidden, true);
    listing(2, "照相机·待审核", "BOTH", "PENDING_REVIEW");
    listing(2, "照相机·已撤回", "BOTH", "WITHDRAWN");
    var actor = AccessSubject.assigned(1);
    for (String word : List.of("相机", "照相机")) {
      for (String sort : List.of("latest", "price-low", "price-high", "preferred")) {
        Set<Long> wanted = new HashSet<>(expected);
        if (!sort.equals("preferred")) wanted.add(own);
        var first = catalog.page(query(word, sort, 1, ""), actor, false);
        var second = catalog.page(query(word, sort, 2, ""), actor, false);
        assertEquals(wanted.size(), first.total());
        assertEquals(wanted.size(), second.total());
        assertEquals(12, first.items().size());
        assertEquals(wanted.size() - 12, second.items().size());
        Set<Long> found = new HashSet<>();
        first.items().forEach(item -> assertTrue(found.add(item.id())));
        second.items().forEach(item -> assertTrue(found.add(item.id())));
        assertEquals(wanted, found);
        assertEquals(wanted.size(), catalog.page(query(word, sort, 1, ""), actor, true).total());
      }
    }
  }

  @Test
  void cameraAliasSearchStillRespectsCatalogFilters() {
    var actor = AccessSubject.assigned(1);
    var selected =
        new CatalogQuery(
            "照相机",
            "digital",
            "虎溪校区",
            new java.math.BigDecimal("3000"),
            "良好",
            "latest",
            1,
            false,
            false,
            "PICKUP");
    assertEquals(
        List.of(1L), catalog.find(selected, actor).stream().map(item -> item.id()).toList());
    for (var rejected :
        List.of(
            new CatalogQuery("照相机", "books", "", null, "", "latest", 1, false, false, ""),
            new CatalogQuery("照相机", "", "沙坪坝校区", null, "", "latest", 1, false, false, ""),
            new CatalogQuery(
                "照相机", "", "", new java.math.BigDecimal("100"), "", "latest", 1, false, false, ""),
            new CatalogQuery("照相机", "", "", null, "近新", "latest", 1, false, false, "")))
      assertEquals(0, catalog.count(rejected, actor));
  }

  @Test
  void discoveryExcludesOwnerBeforeCountingAndPaginating() {
    // 本人商品超过一整页，保证“先分页再排除”的实现无法侥幸通过。
    for (int i = 0; i < 18; i++) listing(1, "发现边界·本人" + i, "BOTH", "AVAILABLE");
    Set<Long> expected = new HashSet<>();
    for (int i = 0; i < 15; i++) expected.add(listing(2, "发现边界·同学" + i, "BOTH", "AVAILABLE"));
    listing(2, "发现边界·待审", "BOTH", "PENDING_REVIEW");
    listing(2, "发现边界·撤回", "BOTH", "WITHDRAWN");
    var actor = AccessSubject.assigned(1);
    for (String sort : Set.of("preferred")) {
      var candidates = catalog.page(query("发现边界", sort, 1, ""), actor, true);
      assertEquals(15, candidates.total());
      assertEquals(
          expected, new HashSet<>(candidates.items().stream().map(item -> item.id()).toList()));
      var first = catalog.page(query("发现边界", sort, 1, ""), actor, false);
      var second = catalog.page(query("发现边界", sort, 2, ""), actor, false);
      assertEquals(12, first.items().size());
      assertEquals(3, second.items().size());
      assertEquals(15, second.total());
      Set<Long> pages = new HashSet<>();
      first.items().forEach(item -> assertTrue(pages.add(item.id())));
      second.items().forEach(item -> assertTrue(pages.add(item.id())));
      assertEquals(expected, pages);
      assertEquals(0, catalog.page(query("发现边界·本人", sort, 1, ""), actor, true).total());
    }
    assertEquals(33, catalog.count(query("发现边界", "latest", 1, ""), actor));
    assertEquals(18, catalog.count(query("发现边界", "preferred", 1, ""), AccessSubject.assigned(2)));
  }

  @Test
  void deliveryFilterIncludesBothModeAndRespectsOtherConditions() {
    long pickup = listing(2, "方式边界·自提", "PICKUP", "AVAILABLE");
    long courier = listing(2, "方式边界·快递", "COURIER", "AVAILABLE");
    long both = listing(2, "方式边界·双方式", "BOTH", "AVAILABLE");
    var actor = AccessSubject.assigned(1);
    for (String sort : Set.of("latest", "preferred")) {
      for (String delivery : Set.of("PICKUP", "COURIER")) {
        var page = catalog.page(query("方式边界", sort, 1, delivery), actor, true);
        assertEquals(
            Set.of(both, delivery.equals("PICKUP") ? pickup : courier),
            new HashSet<>(page.items().stream().map(item -> item.id()).toList()));
        assertEquals(2, page.total());
      }
    }
    assertEquals(
        0,
        catalog.count(
            new CatalogQuery(
                "方式边界", "digital", "", null, "", "preferred", 1, false, false, "COURIER"),
            actor));
  }

  @Test
  void invalidDeliveryAndDiscoveryOnPersonalListsAreRejected() {
    assertThrows(BusinessException.class, () -> query("", "latest", 1, "BOTH"));
    assertThrows(BusinessException.class, () -> query("", "invalid", 1, ""));
    for (String sort : Set.of("preferred")) {
      assertThrows(
          BusinessException.class,
          () -> new CatalogQuery("", "", "", null, "", sort, 1, true, false, ""));
      assertThrows(
          BusinessException.class,
          () -> new CatalogQuery("", "", "", null, "", sort, 1, false, true, ""));
    }
  }

  @Test
  void randomRefreshAvoidsLastItemAndNeverSelectsOwnerOrHiddenStates() {
    database.transaction(
        c -> Sql.update(c, "UPDATE listing SET status='WITHDRAWN' WHERE status='AVAILABLE'"));
    listing(1, "随机边界·本人", "BOTH", "AVAILABLE");
    listing(2, "随机边界·待审", "BOTH", "PENDING_REVIEW");
    listing(2, "随机边界·预订", "BOTH", "RESERVED");
    long first = listing(2, "随机边界·书籍", "PICKUP", "AVAILABLE");
    long second = listing(3, "随机边界·另一校区", "COURIER", "AVAILABLE");
    database.transaction(
        c ->
            Sql.update(
                c, "UPDATE listing SET campus='沙坪坝校区',category='digital' WHERE id=?", second));
    long previous = first;
    for (int index = 0; index < 12; index++) {
      var item = catalog.randomAvailable(AccessSubject.assigned(1), previous).orElseThrow();
      assertEquals(previous == first ? second : first, item.id());
      assertNotEquals(1, item.sellerId());
      assertTrue(item.isAvailable());
      previous = item.id();
    }
  }

  @Test
  void randomHandlesEmptyPoolAndSingleRemainingItem() {
    database.transaction(
        c -> Sql.update(c, "UPDATE listing SET status='WITHDRAWN' WHERE status='AVAILABLE'"));
    listing(1, "随机边界·只有本人", "BOTH", "AVAILABLE");
    var actor = AccessSubject.assigned(1);
    assertTrue(catalog.randomAvailable(actor, 0).isEmpty());
    long single = listing(2, "随机边界·唯一他人商品", "COURIER", "AVAILABLE");
    assertEquals(single, catalog.randomAvailable(actor, 0).orElseThrow().id());
    assertEquals(single, catalog.randomAvailable(actor, single).orElseThrow().id());
    database.transaction(
        c -> Sql.update(c, "UPDATE listing SET status='RESERVED' WHERE id=?", single));
    assertTrue(catalog.randomAvailable(actor, single).isEmpty());
  }
}

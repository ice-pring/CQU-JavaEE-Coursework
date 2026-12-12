package campusloop;

import static org.junit.jupiter.api.Assertions.*;

import campusloop.application.CatalogQuery;
import campusloop.application.ListingPreferences;
import campusloop.authorization.AccessSubject;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.Database;
import campusloop.persistence.SeedData;
import campusloop.persistence.Sql;
import campusloop.persistence.TransactionFailure;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// 使用真实H2验证检索排序、业务范围、派生列事务性与旧库迁移。
final class CatalogSearchIntegrationTest {
  @TempDir static Path directory;
  private static Database database;
  private static CatalogRepository catalog;
  private static final AccessSubject BUYER = AccessSubject.assigned(1);

  @BeforeAll
  static void prepare() throws Exception {
    open();
  }

  private static void open() throws Exception {
    database = new Database(directory.resolve("search"));
    SeedData.initialize(database, Clock.systemUTC(), true);
    catalog = new CatalogRepository(database);
  }

  @BeforeEach
  void clearVisiblePool() {
    database.transaction(
        c -> Sql.update(c, "UPDATE listing SET status='WITHDRAWN' WHERE status='AVAILABLE'"));
  }

  @AfterAll
  static void close() {
    database.close();
  }

  private static long listing(String title, String description, int price) {
    return database.transaction(
        c ->
            Sql.insert(
                c,
                "INSERT INTO"
                    + " listing(title,category,campus,pickup_point,price,original_price,condition_grade,defects,description,image_path,seller_id,status,published_at,delivery_modes)"
                    + " SELECT"
                    + " ?,'digital','虎溪校区','图书馆南门',?,?,'良好','',?,image_path,2,'AVAILABLE',published_at,'BOTH'"
                    + " FROM listing WHERE id=1",
                title,
                price,
                price,
                description));
  }

  private static CatalogQuery query(String word, String sort, int page) {
    return new CatalogQuery(word, "", "", null, "", sort, page, false, false, "");
  }

  private static List<Long> ids(String word, String sort) {
    return catalog.find(query(word, sort, 1), BUYER).stream().map(item -> item.id()).toList();
  }

  @Test
  void favoritesRemainVisibleThroughReservationAndSaleWithReviewBoundaries() {
    long item = listing("收藏生命周期样例", "记录商品状态变化", 100);
    database.transaction(
        c -> Sql.update(c, "INSERT INTO favorite VALUES(1,?,CURRENT_TIMESTAMP)", item));
    var saved = new CatalogQuery("收藏生命周期", "", "", null, "", "latest", 1, true, false, "");
    for (String state : List.of("AVAILABLE", "RESERVED", "SOLD", "WITHDRAWN", "PENDING_REVIEW")) {
      database.transaction(
          c -> Sql.update(c, "UPDATE listing SET status=? WHERE id=?", state, item));
      boolean visible = Set.of("AVAILABLE", "RESERVED", "SOLD").contains(state);
      var page = catalog.page(saved, BUYER, false);
      assertEquals(
          visible ? List.of(item) : List.of(),
          page.items().stream().map(row -> row.id()).toList(),
          state);
      assertEquals(visible ? 1 : 0, page.total(), state);
      assertEquals(visible ? 1 : 0, catalog.count(saved, BUYER), state);
      assertEquals(
          "AVAILABLE".equals(state) ? List.of(item) : List.of(), ids("收藏生命周期", "latest"), state);
      assertTrue(catalog.favoriteIds(1).contains(item), state);
    }
    assertThrows(
        campusloop.application.BusinessException.class,
        () -> catalog.find(saved, (AccessSubject) null));
  }

  @Test
  void soldFavoritesKeepFilteringPaginationAndPersonalHiding() {
    Set<Long> expected = new HashSet<>();
    for (int index = 0; index < 14; index++) {
      long item = listing("成交收藏分页样例" + index, "已完成交接", 100 + index);
      database.transaction(
          c -> {
            Sql.update(c, "UPDATE listing SET status='SOLD' WHERE id=?", item);
            return Sql.update(c, "INSERT INTO favorite VALUES(1,?,CURRENT_TIMESTAMP)", item);
          });
      expected.add(item);
    }
    long unsaved = listing("成交收藏分页未收藏", "保留公开详情", 100);
    database.transaction(
        c -> Sql.update(c, "UPDATE listing SET status='SOLD' WHERE id=?", unsaved));
    var firstQuery = new CatalogQuery("成交收藏分页", "", "", null, "", "latest", 1, true, false, "");
    var secondQuery = new CatalogQuery("成交收藏分页", "", "", null, "", "latest", 2, true, false, "");
    var first = catalog.page(firstQuery, BUYER, false);
    var second = catalog.page(secondQuery, BUYER, false);
    assertEquals(14, first.total());
    assertEquals(14, second.total());
    assertEquals(12, first.items().size());
    assertEquals(2, second.items().size());
    Set<Long> found = new HashSet<>();
    first.items().forEach(item -> assertTrue(found.add(item.id())));
    second.items().forEach(item -> assertTrue(found.add(item.id())));
    assertEquals(expected, found);
    assertEquals(
        7,
        catalog.count(
            new CatalogQuery(
                "成交收藏分页",
                "digital",
                "虎溪校区",
                BigDecimal.valueOf(106),
                "良好",
                "price-low",
                1,
                true,
                false,
                ""),
            BUYER));
    assertEquals(
        0,
        catalog.count(
            new CatalogQuery("成交收藏分页", "books", "", null, "", "latest", 1, true, false, ""),
            BUYER));
    assertEquals(0, catalog.count(firstQuery, AccessSubject.assigned(3)));
    long hidden = first.items().get(0).id();
    var preferences = new ListingPreferences(database, Clock.systemUTC());
    preferences.change(BUYER, hidden, true);
    assertEquals(13, catalog.count(firstQuery, BUYER));
    assertTrue(catalog.favoriteIds(1).contains(hidden));
    preferences.change(BUYER, hidden, false);
    assertEquals(14, catalog.count(firstQuery, BUYER));
  }

  @Test
  void combinesAllWordsAcrossFieldsAndIgnoresTheirInputOrder() {
    long title = listing("头戴式无线耳机", "蓝牙连接", 300);
    long description = listing("学习套装", "无线耳机一副，头戴式设计", 100);
    listing("头戴式有线耳机", "有线连接", 50);
    listing("无线耳机", "入耳式设计", 60);
    for (String words : List.of("无线 头戴式 耳机", "耳机 头戴式 无线", "HEADPHONES 头戴式 无线"))
      assertEquals(List.of(title, description), ids(words, "relevance"));
    long ordinary = listing("校园摄影", "记录日常", 20);
    assertEquals(List.of(ordinary), ids("日常 校园", "relevance"));
    assertEquals(List.of(ordinary), ids("校园日常", "relevance"));
  }

  @Test
  void relevanceRanksExactPhraseAllTitleMixedAndDescriptionInOrder() {
    long exact = listing("微单相机", "保存完好", 500);
    long phrase = listing("闲置微单相机套装", "保存完好", 400);
    long title = listing("相机微单套装", "保存完好", 300);
    long mixed = listing("微单摄影套装", "含一台相机", 200);
    long description = listing("摄影套装", "包含微单相机", 100);
    assertEquals(List.of(exact, phrase, title, mixed, description), ids("微单相机", "relevance"));
    assertEquals(List.of(description, mixed, title, phrase, exact), ids("微单相机", "price-low"));
    assertEquals(List.of(exact, phrase, title, mixed, description), ids("微单相机", "price-high"));
    assertEquals(List.of(description, mixed, title, phrase, exact), ids("微单相机", "latest"));
  }

  @Test
  void normalizesStoredTextAndInputWithoutChangingDisplayOrLiteralMeaning() {
    long keyboard = listing("ＵＳＢ－Ｃ　键盘", "接口可现场检查", 100);
    assertEquals(List.of(keyboard), ids("usb-c KEYBOARD", "relevance"));
    assertEquals(List.of(keyboard), ids("ＵＳＢ－Ｃ　键盘", "relevance"));
    assertEquals("ＵＳＢ－Ｃ　键盘", catalog.get(keyboard).title());
    long exact = listing("相机50%_!Kit", "限时整理", 100);
    listing("相机500Kit", "限时整理", 100);
    assertEquals(List.of(exact), ids("照相机50%_!kit", "relevance"));
    assertTrue(ids("相机' OR '1'='1", "relevance").isEmpty());
    assertTrue(ids("𠀀", "relevance").isEmpty());
  }

  @Test
  void dictionaryCoversMultipleProductFamiliesAndEnglishNames() {
    long bicycle = listing("城市通勤自行车", "含车锁", 400);
    long power = listing("轻便充电宝", "附充电线", 80);
    long laptop = listing("手提电脑", "附电源", 1500);
    assertEquals(List.of(bicycle), ids("单车", "relevance"));
    assertEquals(List.of(bicycle), ids("BICYCLE", "relevance"));
    assertEquals(List.of(power), ids("移动电源", "relevance"));
    assertEquals(List.of(power), ids("power bank", "relevance"));
    assertEquals(List.of(laptop), ids("laptop", "relevance"));
    assertTrue(ids("bikeshare", "relevance").isEmpty());
  }

  @Test
  void relevancePaginationCountsDistinctRowsAndKeepsHiddenAndReviewBoundaries() {
    Set<Long> expected = new HashSet<>();
    for (int index = 0; index < 15; index++) expected.add(listing("无线耳机·编号" + index, "头戴式耳机", 100));
    long hidden = listing("无线耳机·已隐藏", "头戴式", 100);
    new ListingPreferences(database, Clock.systemUTC()).change(BUYER, hidden, true);
    long pending = listing("无线耳机·待审核", "头戴式", 100);
    database.transaction(
        c -> Sql.update(c, "UPDATE listing SET status='PENDING_REVIEW' WHERE id=?", pending));
    var first = catalog.page(query("HEADPHONES 无线", "relevance", 1), BUYER, false);
    var second = catalog.page(query("HEADPHONES 无线", "relevance", 2), BUYER, false);
    assertEquals(15, first.total());
    assertEquals(15, second.total());
    assertEquals(12, first.items().size());
    assertEquals(3, second.items().size());
    Set<Long> found = new HashSet<>();
    first.items().forEach(item -> assertTrue(found.add(item.id())));
    second.items().forEach(item -> assertTrue(found.add(item.id())));
    assertEquals(expected, found);
    assertEquals(15, catalog.count(query("HEADPHONES 无线", "relevance", 1), BUYER));
    assertTrue(
        catalog.page(query("HEADPHONES 无线", "relevance", 3), BUYER, false).items().isEmpty());
  }

  @Test
  void favoritesOwnerPreferenceAndCampusFiltersUseTheSameSearchPlan() {
    long own = listing("头戴式无线耳机", "校内自提", 100);
    long other = listing("无线头戴式耳机", "校内自提", 200);
    long far = listing("无线耳机·头戴式", "仅快递", 300);
    database.transaction(
        c -> {
          Sql.update(c, "UPDATE listing SET seller_id=1 WHERE id=?", own);
          Sql.update(
              c, "UPDATE listing SET campus='沙坪坝校区',delivery_modes='COURIER' WHERE id=?", far);
          Sql.update(
              c,
              "INSERT INTO favorite(user_id,listing_id,created_at) VALUES(1,?,CURRENT_TIMESTAMP)",
              other);
          return null;
        });
    var favorites =
        new CatalogQuery("HEADPHONES 无线", "", "", null, "", "relevance", 1, true, false, "");
    assertEquals(
        List.of(other), catalog.find(favorites, BUYER).stream().map(item -> item.id()).toList());
    var pickup =
        new CatalogQuery(
            "HEADPHONES 无线", "digital", "虎溪校区", null, "良好", "relevance", 1, false, false, "PICKUP");
    assertEquals(
        Set.of(own, other),
        new HashSet<>(catalog.find(pickup, BUYER).stream().map(item -> item.id()).toList()));
    assertEquals(
        Set.of(other, far),
        new HashSet<>(
            catalog.candidates(query("HEADPHONES 无线", "preferred", 1), BUYER).stream()
                .map(item -> item.id())
                .toList()));
    var mine = new CatalogQuery("HEADPHONES 无线", "", "", null, "", "relevance", 1, false, true, "");
    assertEquals(List.of(own), catalog.find(mine, BUYER).stream().map(item -> item.id()).toList());
  }

  @Test
  void editsUpdateSearchAtomicallyAndRolledBackEditsLeaveNoSearchTrace() {
    long item = listing("旧键盘", "按键可检查", 80);
    assertThrows(
        TransactionFailure.class,
        () ->
            database.transaction(
                c -> {
                  Sql.update(c, "UPDATE listing SET title='新相机' WHERE id=?", item);
                  throw new SQLException("模拟后续写入失败");
                }));
    assertEquals(List.of(item), ids("keyboard", "relevance"));
    assertTrue(ids("camera", "relevance").isEmpty());
    database.transaction(
        c ->
            Sql.update(
                c, "UPDATE listing SET title='ＣＡＭＥＲＡ',description='镜头可检查' WHERE id=?", item));
    assertEquals(List.of(item), ids("相机", "relevance"));
    assertTrue(ids("keyboard", "relevance").isEmpty());
    database.transaction(
        c -> Sql.update(c, "UPDATE listing SET status='WITHDRAWN' WHERE id=?", item));
    assertTrue(ids("camera", "relevance").isEmpty());
  }

  @Test
  void legacyDatabaseBackfillsSearchColumnsAndRepeatedInitializationKeepsData() throws Exception {
    long item = listing("ＣＡＭＥＲＡ", "旧数据仍需可检索", 80);
    // 去掉本次新增派生列与函数，重建升级前的数据形态，再实际重启迁移。
    database.read(
        c -> {
          Sql.update(c, "ALTER TABLE listing DROP COLUMN search_title");
          Sql.update(c, "ALTER TABLE listing DROP COLUMN search_description");
          Sql.update(c, "ALTER TABLE listing DROP COLUMN search_model");
          Sql.update(c, "DROP ALIAS CATALOG_SEARCH_TEXT");
          return null;
        });
    database.close();
    open();
    assertEquals(List.of(item), ids("相机", "relevance"));
    SeedData.initialize(database, Clock.systemUTC(), true);
    assertEquals(List.of(item), ids("相机", "relevance"));
    assertEquals("ＣＡＭＥＲＡ", catalog.get(item).title());
  }
}

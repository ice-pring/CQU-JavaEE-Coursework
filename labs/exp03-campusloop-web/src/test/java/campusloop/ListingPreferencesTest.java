package campusloop;

import static org.junit.jupiter.api.Assertions.*;

import campusloop.application.BusinessException;
import campusloop.application.CatalogQuery;
import campusloop.application.ListingPreferences;
import campusloop.authorization.AccessSubject;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.Database;
import campusloop.persistence.MemberRepository;
import campusloop.persistence.SeedData;
import campusloop.persistence.Sql;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// 账号隔离、恢复、公开内容快照及随机候选集使用真实数据库验证。
final class ListingPreferencesTest {
  @TempDir Path directory;
  private Database database;
  private CatalogRepository catalog;
  private ListingPreferences preferences;
  private final AccessSubject buyer = AccessSubject.assigned(1);

  @BeforeEach
  void prepare() throws Exception {
    database = new Database(directory.resolve("preferences"));
    SeedData.initialize(database, Clock.systemUTC(), true);
    catalog = new CatalogRepository(database);
    preferences = new ListingPreferences(database, Clock.systemUTC());
  }

  @AfterEach
  void close() {
    database.close();
  }

  private static CatalogQuery query() {
    return new CatalogQuery("", "", "", null, "", "latest", 1, false, false, "");
  }

  @Test
  void hidingAndRestoringArePrivateAndPreserveFavorites() {
    preferences.change(buyer, 2, true);
    preferences.change(buyer, 2, true);
    assertEquals(1L, preferences.page(buyer, 1).get("total"));
    assertTrue(catalog.find(query(), buyer).stream().noneMatch(item -> item.id() == 2));
    assertTrue(catalog.publicBySeller(3, 1).stream().noneMatch(item -> item.id() == 2));
    assertTrue(
        catalog.find(query(), AccessSubject.assigned(2)).stream().anyMatch(item -> item.id() == 2));
    preferences.change(AccessSubject.assigned(2), 2, false);
    assertEquals(1L, preferences.page(buyer, 1).get("total"));
    preferences.change(buyer, 2, false);
    preferences.change(buyer, 2, false);
    assertEquals(0L, preferences.page(buyer, 1).get("total"));
    assertTrue(catalog.find(query(), buyer).stream().anyMatch(item -> item.id() == 2));
    assertTrue(catalog.favoriteIds(1).contains(2L));
  }

  @Test
  void homeFavoriteCountMatchesVisibleListThroughStatusChangesAndHiding() {
    var saved = new CatalogQuery("", "", "", null, "", "latest", 1, true, false, "");
    var members = new MemberRepository(database);
    for (String state : List.of("AVAILABLE", "RESERVED", "SOLD", "WITHDRAWN", "PENDING_REVIEW")) {
      database.transaction(c -> Sql.update(c, "UPDATE listing SET status=? WHERE id=2", state));
      long expected = List.of("AVAILABLE", "RESERVED", "SOLD").contains(state) ? 2L : 1L;
      assertEquals(expected, members.home(buyer).get("favorites"), state);
      assertEquals(catalog.count(saved, buyer), members.home(buyer).get("favorites"), state);
    }
    database.transaction(c -> Sql.update(c, "UPDATE listing SET status='AVAILABLE' WHERE id=2"));
    preferences.change(buyer, 2, true);
    assertEquals(1L, members.home(buyer).get("favorites"));
    preferences.change(buyer, 2, false);
    assertEquals(2L, members.home(buyer).get("favorites"));
  }

  @Test
  void recoveryUsesOriginalPublicTitleAfterSellerWithdrawsAndEdits() {
    String original = catalog.get(2).title();
    preferences.change(buyer, 2, true);
    database.transaction(
        c ->
            Sql.update(
                c, "UPDATE listing SET title='新的待审私密内容',status='PENDING_REVIEW' WHERE id=2"));
    @SuppressWarnings("unchecked")
    var entries = (List<Map<String, Object>>) preferences.page(buyer, 1).get("items");
    assertEquals(original, entries.get(0).get("title"));
    preferences.change(buyer, 2, false);
    assertEquals("PENDING_REVIEW", catalog.get(2).status());
  }

  @Test
  void randomPoolCanBecomeEmptyAndRecoverOneItem() {
    for (var item : catalog.page(query(), buyer, true).items())
      if (item.sellerId() != 1) preferences.change(buyer, item.id(), true);
    assertTrue(catalog.randomAvailable(buyer, 0).isEmpty());
    preferences.change(buyer, 2, false);
    assertEquals(2, catalog.randomAvailable(buyer, 2).orElseThrow().id());
  }

  @Test
  void ownerUnavailableUnknownAndWorkAccountsCannotHideGoods() {
    assertEquals(
        422,
        assertThrows(
                BusinessException.class,
                () -> preferences.change(AccessSubject.assigned(2), 1, true))
            .getStatus());
    assertEquals(
        404,
        assertThrows(BusinessException.class, () -> preferences.change(buyer, 999999, true))
            .getStatus());
    assertEquals(
        403,
        assertThrows(
                BusinessException.class,
                () -> preferences.change(AccessSubject.assigned(5), 2, true))
            .getStatus());
    database.transaction(c -> Sql.update(c, "UPDATE listing SET status='WITHDRAWN' WHERE id=2"));
    assertEquals(
        404,
        assertThrows(BusinessException.class, () -> preferences.change(buyer, 2, true))
            .getStatus());
  }

  @Test
  void recoveryPaginationClampsAfterLastPageIsRestored() {
    for (int i = 0; i < 22; i++) {
      String title = "恢复分页" + i;
      long id =
          database.transaction(
              c ->
                  Sql.insert(
                      c,
                      "INSERT INTO"
                          + " listing(title,category,campus,pickup_point,price,original_price,condition_grade,defects,description,image_path,seller_id,status,published_at)"
                          + " SELECT"
                          + " ?,category,campus,pickup_point,price,original_price,condition_grade,defects,description,image_path,seller_id,'AVAILABLE',published_at"
                          + " FROM listing WHERE id=1",
                      title));
      preferences.change(buyer, id, true);
    }
    assertEquals(22L, preferences.page(buyer, 1).get("total"));
    @SuppressWarnings("unchecked")
    var last = (List<Map<String, Object>>) preferences.page(buyer, 2).get("items");
    assertEquals(2, last.size());
    for (var item : last) preferences.change(buyer, (Long) item.get("id"), false);
    assertEquals(1, preferences.page(buyer, 2).get("page"));
    assertEquals(20L, preferences.page(buyer, 1).get("total"));
  }
}

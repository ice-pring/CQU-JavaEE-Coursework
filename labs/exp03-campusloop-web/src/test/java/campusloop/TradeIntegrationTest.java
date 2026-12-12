package campusloop;

import static org.junit.jupiter.api.Assertions.*;

import campusloop.application.BusinessException;
import campusloop.application.CatalogQuery;
import campusloop.application.OrderService;
import campusloop.domain.OrderStatus;
import campusloop.matching.MatchCriteria;
import campusloop.matching.MatchScorer;
import campusloop.matching.RankingPolicyFactory;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.Database;
import campusloop.persistence.OrderRepository;
import campusloop.persistence.SeedData;
import campusloop.persistence.Sql;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

// 使用独立的真实H2文件库，检查竞争、回滚、状态与历史快照。
final class TradeIntegrationTest {
  private static Database db;
  private static OrderService service;
  private static CatalogRepository catalog;
  private static OrderRepository orders;
  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-11-01T10:00:00Z"), ZoneOffset.UTC);

  @BeforeAll
  static void prepare() throws Exception {
    db = new Database(Files.createTempDirectory("campusloop-jdbc-").resolve("test"));
    SeedData.initialize(db, CLOCK, true);
    catalog = new CatalogRepository(db);
    orders = new OrderRepository(db);
    service = new OrderService(db, CLOCK);
    db.transaction(
        connection -> {
          for (int index = 100; index < 120; index++)
            Sql.update(
                connection,
                "INSERT INTO app_user(id,username,display_name,password_hash,avatar_color,campus)"
                    + " SELECT ?,?,? ,password_hash,'mint','虎溪校区' FROM app_user WHERE id=1",
                index,
                "buyer" + index,
                "测试买家" + index);
          Sql.update(
              connection,
              "INSERT INTO auth_user_role(user_id,role_code) SELECT id,'MEMBER' FROM app_user WHERE"
                  + " id BETWEEN 100 AND 119");
          return null;
        });
  }

  @AfterAll
  static void close() {
    db.close();
  }

  private static long item() {
    return db.transaction(
        connection ->
            Sql.insert(
                connection,
                "INSERT INTO"
                    + " listing(title,category,campus,pickup_point,price,original_price,condition_grade,defects,description,image_path,seller_id,status,published_at)"
                    + " SELECT"
                    + " title,category,campus,pickup_point,price,original_price,condition_grade,defects,description,image_path,seller_id,'AVAILABLE',published_at"
                    + " FROM listing WHERE id=1"));
  }

  private static String key() {
    return UUID.randomUUID().toString();
  }

  private static long count(String sql, Object... arguments) {
    return db.read(
        connection -> {
          try (var statement = Sql.prepare(connection, sql, arguments);
              var rows = statement.executeQuery()) {
            rows.next();
            return rows.getLong(1);
          }
        });
  }

  @Test
  void twentyBuyersCreateOnlyOneActiveReservation() throws Exception {
    long item = item();
    var executor = Executors.newFixedThreadPool(20);
    CountDownLatch ready = new CountDownLatch(20), start = new CountDownLatch(1);
    List<java.util.concurrent.Future<Long>> futures = new ArrayList<>();
    try {
      for (long actor = 100; actor < 120; actor++) {
        long buyer = actor;
        futures.add(
            executor.submit(
                () -> {
                  ready.countDown();
                  assertTrue(start.await(10, TimeUnit.SECONDS));
                  try {
                    return service.create(buyer, item, 1, key());
                  } catch (BusinessException error) {
                    assertEquals(409, error.getStatus());
                    return -1L;
                  }
                }));
      }
      assertTrue(ready.await(10, TimeUnit.SECONDS));
      start.countDown();
      int success = 0;
      for (var future : futures) if (future.get(15, TimeUnit.SECONDS) > 0) success++;
      assertEquals(1, success);
      assertEquals(1, count("SELECT COUNT(*) FROM active_reservation WHERE listing_id=?", item));
      assertEquals(1, count("SELECT COUNT(*) FROM trade_order WHERE listing_id=?", item));
      assertEquals(
          1,
          count(
              "SELECT COUNT(*) FROM order_event e JOIN trade_order o ON e.order_id=o.id WHERE"
                  + " o.listing_id=?",
              item));
      assertEquals("RESERVED", catalog.get(item).status());
    } finally {
      start.countDown();
      executor.shutdownNow();
      assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
    }
  }

  @Test
  void sameRequestReturnsSameOrderAndRejectsDifferentContent() {
    long item = item();
    String key = key();
    long id = service.create(1, item, 1, key);
    assertEquals(id, service.create(1, item, 1, key));
    assertEquals(1, count("SELECT COUNT(*) FROM trade_order WHERE listing_id=?", item));
    assertEquals(
        409,
        assertThrows(BusinessException.class, () -> service.create(1, item, 2, key)).getStatus());
  }

  @Test
  void validFulfillmentCompletesAndReleasesReservation() {
    long item = item(), id = service.create(1, item, 1, key());
    assertEquals(
        403,
        assertThrows(BusinessException.class, () -> service.act(5, id, "accept", 1, key()))
            .getStatus());
    assertEquals(
        403,
        assertThrows(BusinessException.class, () -> service.act(1, id, "accept", 1, key()))
            .getStatus());
    service.act(2, id, "accept", 1, key());
    service.act(2, id, "handover", 2, key());
    assertEquals(
        409,
        assertThrows(BusinessException.class, () -> service.act(1, id, "cancel", 3, key()))
            .getStatus());
    service.act(1, id, "confirm", 3, key());
    assertEquals(OrderStatus.COMPLETED, orders.get(id, 1).status());
    assertEquals("SOLD", catalog.get(item).status());
    assertEquals(0, count("SELECT COUNT(*) FROM active_reservation WHERE listing_id=?", item));
    assertEquals(4, orders.events(id, 1).size());
  }

  @Test
  void cancellationRestoresAvailabilityAndAllowsNewReservation() {
    long item = item(), id = service.create(1, item, 1, key());
    service.act(1, id, "cancel", 1, key());
    assertEquals("AVAILABLE", catalog.get(item).status());
    long next = service.create(3, item, 1, key());
    assertNotEquals(id, next);
    assertEquals(1, count("SELECT COUNT(*) FROM active_reservation WHERE listing_id=?", item));
    assertEquals(OrderStatus.CANCELLED, orders.get(id, 1).status());
  }

  @Test
  void oldVersionAndSelfPurchaseLeaveNoOrder() {
    long item = item();
    assertEquals(
        403,
        assertThrows(BusinessException.class, () -> service.create(2, item, 1, key())).getStatus());
    assertEquals(
        409,
        assertThrows(BusinessException.class, () -> service.create(1, item, 2, key())).getStatus());
    assertEquals(0, count("SELECT COUNT(*) FROM trade_order WHERE listing_id=?", item));
    assertEquals("AVAILABLE", catalog.get(item).status());
  }

  @Test
  void lateFailureRollsBackOrderReservationListingAndNotification() {
    long item = item();
    long messages = count("SELECT COUNT(*) FROM user_message");
    db.read(
        connection -> {
          Sql.update(
              connection,
              "ALTER TABLE order_event ADD CONSTRAINT test_late_failure CHECK(action<>'create')"
                  + " NOCHECK");
          return null;
        });
    try {
      assertThrows(IllegalStateException.class, () -> service.create(1, item, 1, key()));
      assertEquals(0, count("SELECT COUNT(*) FROM trade_order WHERE listing_id=?", item));
      assertEquals(0, count("SELECT COUNT(*) FROM active_reservation WHERE listing_id=?", item));
      assertEquals(messages, count("SELECT COUNT(*) FROM user_message"));
      assertEquals("AVAILABLE", catalog.get(item).status());
    } finally {
      db.read(
          connection -> {
            Sql.update(connection, "ALTER TABLE order_event DROP CONSTRAINT test_late_failure");
            return null;
          });
    }
  }

  @Test
  void orderSnapshotKeepsOriginalContent() {
    long item = item(), id = service.create(1, item, 1, key());
    var before = orders.get(id, 1);
    db.transaction(
        connection -> {
          Sql.update(
              connection,
              "UPDATE listing SET title='变更后的商品标题',price=1.00,content_version=2 WHERE id=?",
              item);
          return null;
        });
    var after = orders.get(id, 1);
    assertEquals(before.title(), after.title());
    assertEquals(before.price(), after.price());
    assertEquals(1, after.contentVersion());
  }

  @Test
  void displayedContributionsAddToTotalAcrossStrategies() {
    var listing = catalog.get(2);
    for (var policy : RankingPolicyFactory.available()) {
      for (String budget : List.of("260", "261.01", "9999.99")) {
        var score =
            MatchScorer.score(
                listing,
                MatchCriteria.of(new BigDecimal(budget), null, null, null, false, "图书馆南门"),
                policy);
        BigDecimal sum =
            score.displayContributions().values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, sum.compareTo(new BigDecimal(score.totalText())));
      }
      var absent = MatchScorer.score(listing, MatchCriteria.empty(), policy);
      assertEquals("100.0", absent.totalText());
      assertEquals(1, absent.contributions().size());
    }
  }

  @Test
  void courierOnlyListingCannotEarnPickupPointsFromItsOldLocation() {
    var original = catalog.get(2);
    var preferences = MatchCriteria.of(null, null, null, null, false, original.pickupPoint());
    var policy = RankingPolicyFactory.create("LOCATION_FIRST");
    try {
      for (String mode : List.of("PICKUP", "BOTH", "COURIER")) {
        db.transaction(c -> Sql.update(c, "UPDATE listing SET delivery_modes=? WHERE id=2", mode));
        var score = MatchScorer.score(catalog.get(2), preferences, policy);
        assertEquals(
            0,
            score
                .rawScore(campusloop.matching.ScoreComponent.LOCATION)
                .orElseThrow()
                .compareTo("COURIER".equals(mode) ? BigDecimal.ZERO : BigDecimal.ONE));
      }
    } finally {
      db.transaction(
          c ->
              Sql.update(
                  c, "UPDATE listing SET delivery_modes=? WHERE id=2", original.deliveryModes()));
    }
  }

  @Test
  void queryLiteralWildcardsDoNotExpandSearchAndInvalidBudgetFails() {
    CatalogQuery query = new CatalogQuery("%_", "", "", null, "", "latest", 1, false, false, "");
    assertEquals(0, catalog.count(query, 0));
    for (String invalid : List.of("0", "-0.01", "1.001", "100000000"))
      assertThrows(
          BusinessException.class,
          () ->
              new CatalogQuery(
                  "", "", "", new BigDecimal(invalid), "", "latest", 1, false, false, ""));
  }

  @Test
  void frozenBuyerCanFulfillExistingOrderWhileNewTradingIsBlocked() {
    long first = item(), second = item(), id = service.create(1, first, 1, key());
    db.governance(
        connection -> {
          Sql.update(connection, "UPDATE app_user SET frozen=TRUE WHERE id=1");
          return null;
        });
    try {
      assertEquals(
          403,
          assertThrows(BusinessException.class, () -> service.create(1, second, 1, key()))
              .getStatus());
      service.act(2, id, "accept", 1, key());
      service.act(2, id, "handover", 2, key());
      service.act(1, id, "confirm", 3, key());
      assertEquals(OrderStatus.COMPLETED, orders.get(id, 1).status());
      assertEquals("AVAILABLE", catalog.get(second).status());
    } finally {
      db.governance(
          connection -> {
            Sql.update(connection, "UPDATE app_user SET frozen=FALSE WHERE id=1");
            return null;
          });
    }
  }
}

package campusloop;

import static org.junit.jupiter.api.Assertions.*;

import campusloop.application.AccountService;
import campusloop.application.BusinessException;
import campusloop.application.FeedbackService;
import campusloop.application.ListingDraft;
import campusloop.application.ListingService;
import campusloop.application.OrderService;
import campusloop.persistence.CatalogRepository;
import campusloop.persistence.Database;
import campusloop.persistence.FeedbackRepository;
import campusloop.persistence.MemberRepository;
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
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// 使用真实JDBC验证发布重审、成交评价、工作区数据隔离及竞争后的持久化状态。
final class MemberIntegrationTest {
  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-11-01T10:00:00Z"), ZoneOffset.UTC);
  private static Database db;
  private static ListingService listings;
  private static OrderService trading;
  private static FeedbackService feedback;
  private static CatalogRepository catalog;
  private static MemberRepository members;
  private static FeedbackRepository feedbackReads;
  private static OrderRepository orders;

  @BeforeAll
  static void prepare() throws Exception {
    db = new Database(Files.createTempDirectory("campusloop-member-").resolve("test"));
    SeedData.initialize(db, CLOCK, true);
    listings = new ListingService(db, CLOCK);
    trading = new OrderService(db, CLOCK);
    feedback = new FeedbackService(db, CLOCK);
    catalog = new CatalogRepository(db);
    members = new MemberRepository(db);
    feedbackReads = new FeedbackRepository(db);
    orders = new OrderRepository(db);
  }

  @AfterAll
  static void close() {
    db.close();
  }

  private static ListingDraft draft() {
    return new ListingDraft(
        "测试闲置",
        "digital",
        "虎溪校区",
        "图书馆南门",
        new BigDecimal("138.00"),
        "良好",
        "可现场检查设备状态。",
        "按键有轻微使用痕迹。");
  }

  private static long item(long seller) {
    return listings.publish(seller, draft(), "assets/images/keyboard.jpg");
  }

  private static long available() {
    long id = item(2);
    listings.review(5, id, 1, 1, "approve", "");
    return id;
  }

  private static long completed() {
    long id = trading.create(1, available(), 1, UUID.randomUUID().toString());
    trading.act(2, id, "accept", 1, UUID.randomUUID().toString());
    trading.act(2, id, "handover", 2, UUID.randomUUID().toString());
    trading.act(1, id, "confirm", 3, UUID.randomUUID().toString());
    return id;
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

  private static void fails(int status, org.junit.jupiter.api.function.Executable work) {
    assertEquals(status, assertThrows(BusinessException.class, work).getStatus());
  }

  @Test
  void publicationAndApprovalPersistTheirEvidenceTogether() {
    long id = item(2);
    assertEquals("PENDING_REVIEW", catalog.get(id).status());
    assertEquals(1, count("SELECT COUNT(*) FROM listing_event WHERE listing_id=?", id));
    listings.review(5, id, 1, 1, "approve", "描述完整，建议交接时试用。");
    assertEquals("AVAILABLE", catalog.get(id).status());
    assertEquals(2, catalog.get(id).rowVersion());
    assertEquals(2, members.history(id, 2).size());
    assertEquals(
        1, count("SELECT COUNT(*) FROM user_message WHERE listing_id=? AND user_id=2", id));
  }

  @Test
  void rejectionRequiresActionableReasonAndKeepsStateWhenMissing() {
    long id = item(2);
    fails(422, () -> listings.review(5, id, 1, 1, "reject", "  "));
    assertEquals("PENDING_REVIEW", catalog.get(id).status());
    assertEquals(1, members.history(id, 2).size());
    assertEquals(0, count("SELECT COUNT(*) FROM user_message WHERE listing_id=?", id));
    listings.review(5, id, 1, 1, "reject", "请补充按键磨损情况。");
    assertEquals("WITHDRAWN", catalog.get(id).status());
    assertEquals("请补充按键磨损情况。", members.history(id, 2).get(0).get("reason"));
  }

  @Test
  void reviewReasonAtFiveHundredCharactersIsPersistedWithoutTruncation() {
    long id = item(2);
    String reason = "改".repeat(500);
    listings.review(5, id, 1, 1, "reject", reason);
    assertEquals(reason, members.history(id, 2).get(0).get("reason"));
    assertEquals(
        1, count("SELECT COUNT(*) FROM user_message WHERE listing_id=? AND LENGTH(body)=500", id));
    long another = item(2);
    fails(422, () -> listings.review(5, another, 1, 1, "reject", reason + "改"));
    assertEquals("PENDING_REVIEW", catalog.get(another).status());
  }

  @Test
  void selfReviewWrongRoleAndStaleVersionsLeaveNoApproval() {
    long own = item(2), id = item(2);
    db.transaction(c -> Sql.update(c, "UPDATE listing SET seller_id=5 WHERE id=?", own));
    fails(403, () -> listings.review(5, own, 1, 1, "approve", ""));
    fails(403, () -> listings.review(1, id, 1, 1, "approve", ""));
    fails(409, () -> listings.review(5, id, 2, 1, "approve", ""));
    fails(409, () -> listings.review(5, id, 1, 2, "approve", ""));
    assertEquals("PENDING_REVIEW", catalog.get(id).status());
    assertEquals("PENDING_REVIEW", catalog.get(own).status());
    assertEquals(1, members.history(id, 2).size());
  }

  @Test
  void withdrawalEditingAndReapprovalAdvanceContentOnce() {
    long id = available();
    listings.withdraw(2, id, 2);
    listings.resubmit(
        2,
        id,
        3,
        new ListingDraft(
            "更新后的键盘", "digital", "沙坪坝校区", "主教学楼前", new BigDecimal("120"), "近新", "补充后的使用说明。", ""),
        null);
    var updated = catalog.get(id);
    assertEquals("PENDING_REVIEW", updated.status());
    assertEquals(2, updated.contentVersion());
    assertEquals(4, updated.rowVersion());
    assertEquals("assets/images/keyboard.jpg", updated.image());
    fails(409, () -> listings.resubmit(2, id, 3, draft(), null));
    fails(409, () -> listings.review(5, id, 1, 1, "approve", ""));
    listings.review(5, id, 4, 2, "approve", "");
    assertEquals("AVAILABLE", catalog.get(id).status());
    assertEquals(5, members.history(id, 2).size());
    fails(409, () -> trading.create(1, id, 1, UUID.randomUUID().toString()));
    assertEquals(0, count("SELECT COUNT(*) FROM trade_order WHERE listing_id=?", id));
  }

  @Test
  void pendingCanBeWithdrawnAndForeignOwnerCannotEditOrReadHistory() {
    long id = item(2);
    fails(404, () -> listings.withdraw(1, id, 1));
    fails(404, () -> listings.resubmit(1, id, 1, draft(), null));
    fails(404, () -> members.history(id, 1));
    listings.withdraw(2, id, 1);
    assertEquals("WITHDRAWN", catalog.get(id).status());
    fails(409, () -> listings.withdraw(2, id, 1));
    assertEquals(2, count("SELECT COUNT(*) FROM listing_event WHERE listing_id=?", id));
  }

  @Test
  void deletingWithdrawnListingRemovesItFromPublishedViewsAndPreservesOrderSnapshot() {
    var buyer = campusloop.authorization.AccessSubject.assigned(1);
    var seller = campusloop.authorization.AccessSubject.assigned(2);
    long id = available();
    long order = trading.create(1, id, 1, UUID.randomUUID().toString());
    int reserved = catalog.get(id).rowVersion();
    fails(409, () -> listings.delete(seller, id, reserved));
    trading.act(1, order, "cancel", 1, UUID.randomUUID().toString());
    int version = catalog.get(id).rowVersion();
    fails(409, () -> listings.delete(seller, id, version));
    listings.withdraw(seller, id, version);
    int withdrawn = catalog.get(id).rowVersion();
    fails(409, () -> listings.delete(seller, id, version));
    fails(404, () -> listings.delete(buyer, id, withdrawn));
    long before = ((Number) members.home(seller).get("listings")).longValue();
    long withdrawnBefore = ((Number) members.mine(seller, "WITHDRAWN", 1).get("total")).longValue();
    listings.delete(seller, id, withdrawn);
    assertEquals(before - 1, members.home(seller).get("listings"));
    assertEquals(before - 1, members.mine(seller, "all", 1).get("total"));
    assertEquals(withdrawnBefore - 1, members.mine(seller, "WITHDRAWN", 1).get("total"));
    assertEquals("DELETED", catalog.get(id).status());
    fails(404, () -> catalog.detail(id, seller));
    assertEquals(draft().title(), orders.get(order, buyer).title());
    assertEquals(campusloop.domain.OrderStatus.CANCELLED, orders.get(order, buyer).status());
    assertEquals("卖家删除商品", members.history(id, seller).get(0).get("label"));
  }

  @Test
  void availableReservedAndSoldContentHaveExplicitEditingBoundaries() {
    long id = available();
    fails(409, () -> listings.resubmit(2, id, 2, draft(), null));
    long order = trading.create(1, id, 1, UUID.randomUUID().toString());
    fails(409, () -> listings.withdraw(2, id, 3));
    fails(409, () -> listings.resubmit(2, id, 3, draft(), null));
    assertEquals(1, count("SELECT COUNT(*) FROM active_reservation WHERE listing_id=?", id));
    trading.act(2, order, "accept", 1, UUID.randomUUID().toString());
    trading.act(2, order, "handover", 2, UUID.randomUUID().toString());
    trading.act(1, order, "confirm", 3, UUID.randomUUID().toString());
    fails(409, () -> listings.withdraw(2, id, catalog.get(id).rowVersion()));
    assertEquals("SOLD", catalog.get(id).status());
  }

  @Test
  void frozenSellerCanWithdrawButCannotPublishOrResubmit() {
    long id = available();
    db.governance(
        connection -> {
          Sql.update(connection, "UPDATE app_user SET frozen=TRUE WHERE id=2");
          return null;
        });
    try {
      listings.withdraw(2, id, 2);
      fails(403, () -> item(2));
      fails(403, () -> listings.resubmit(2, id, 3, draft(), null));
      assertEquals("WITHDRAWN", catalog.get(id).status());
      assertEquals(1, catalog.get(id).contentVersion());
    } finally {
      db.governance(
          connection -> {
            Sql.update(connection, "UPDATE app_user SET frozen=FALSE WHERE id=2");
            return null;
          });
    }
  }

  @Test
  void cancelledOrderKeepsItsCoverWhenListingChanges() {
    long id = available(), order = trading.create(1, id, 1, UUID.randomUUID().toString());
    trading.act(1, order, "cancel", 1, UUID.randomUUID().toString());
    listings.withdraw(2, id, catalog.get(id).rowVersion());
    listings.resubmit(
        2,
        id,
        catalog.get(id).rowVersion(),
        draft(),
        "media/00000000-0000-0000-0000-000000000001.png");
    assertEquals("assets/images/keyboard.jpg", orders.get(order, 1).image());
    assertNotEquals(orders.get(order, 1).image(), catalog.get(id).image());
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "-0.01", "0.001", "1.001", "100000000"})
  void invalidPriceNeverCreatesPublication(String price) {
    long before = count("SELECT COUNT(*) FROM listing");
    fails(
        422,
        () ->
            new ListingDraft("键盘", "digital", "虎溪校区", "南门", new BigDecimal(price), "良好", "说明", ""));
    assertEquals(before, count("SELECT COUNT(*) FROM listing"));
  }

  @Test
  void draftTextAndMoneyAdjacentBoundariesAreAcceptedPrecisely() {
    new ListingDraft(
        "题".repeat(80),
        "digital",
        "虎溪校区",
        "地".repeat(80),
        new BigDecimal("0.01"),
        "可用",
        "描".repeat(3000),
        "痕".repeat(500));
    new ListingDraft("题", "digital", "虎溪校区", "地", new BigDecimal("99999999.99"), "近新", "描", null);
    fails(422, () -> new ListingDraft(null, "digital", "虎溪校区", "地", BigDecimal.ONE, "良好", "描", ""));
    fails(
        422,
        () ->
            new ListingDraft(
                "题".repeat(81), "digital", "虎溪校区", "地", BigDecimal.ONE, "良好", "描", ""));
    fails(
        422,
        () ->
            new ListingDraft(
                "题", "digital", "虎溪校区", "地", BigDecimal.ONE, "良好", "描".repeat(3001), ""));
    fails(
        422,
        () ->
            new ListingDraft(
                "题", "digital", "虎溪校区", "地", BigDecimal.ONE, "良好", "描", "痕".repeat(501)));
    fails(422, () -> new ListingDraft("题", "bogus", "虎溪校区", "地", BigDecimal.ONE, "良好", "描", ""));
  }

  @Test
  void lateListingEventFailureRollsBackPublication() {
    long before = count("SELECT COUNT(*) FROM listing");
    db.read(
        connection -> {
          Sql.update(
              connection,
              "ALTER TABLE listing_event ADD CONSTRAINT test_submit_failure CHECK(action<>'submit')"
                  + " NOCHECK");
          return null;
        });
    try {
      assertThrows(IllegalStateException.class, () -> item(2));
      assertEquals(before, count("SELECT COUNT(*) FROM listing"));
    } finally {
      db.read(
          connection -> {
            Sql.update(connection, "ALTER TABLE listing_event DROP CONSTRAINT test_submit_failure");
            return null;
          });
    }
  }

  @Test
  void notificationFailureKeepsApprovalAndRecoversFromOutbox() {
    long id = item(2);
    db.read(
        connection -> {
          Sql.update(
              connection,
              "ALTER TABLE user_message ADD CONSTRAINT test_review_notice_failure CHECK(listing_id"
                  + " IS NULL) NOCHECK");
          return null;
        });
    try {
      listings.review(5, id, 1, 1, "approve", "");
      assertEquals("AVAILABLE", catalog.get(id).status());
      assertEquals(2, catalog.get(id).rowVersion());
      assertEquals(2, members.history(id, 2).size());
      assertEquals(0, count("SELECT COUNT(*) FROM user_message WHERE listing_id=?", id));
      assertEquals(
          1,
          count(
              "SELECT COUNT(*) FROM notification_event e JOIN notification_delivery d ON"
                  + " d.event_id=e.id WHERE e.source_kind='LISTING' AND e.source_id=? AND"
                  + " d.delivered_at IS NULL AND d.attempts=1",
              id));
    } finally {
      db.read(
          connection -> {
            Sql.update(
                connection, "ALTER TABLE user_message DROP CONSTRAINT test_review_notice_failure");
            return null;
          });
    }
    var recovered =
        new campusloop.reliability.NotificationEvents(
                db, Clock.offset(CLOCK, java.time.Duration.ofSeconds(3)))
            .dispatchDue(16);
    assertEquals(1, recovered.delivered());
    assertEquals(1, count("SELECT COUNT(*) FROM user_message WHERE listing_id=?", id));
  }

  @Test
  void purchaseAndWithdrawalCompeteForSameListingWithoutLostUpdate() throws Exception {
    long id = available();
    var results =
        race(
            List.of(
                () -> trading.create(1, id, 1, UUID.randomUUID().toString()),
                () -> {
                  listings.withdraw(2, id, 2);
                  return id;
                }));
    assertEquals(1, results.stream().filter(value -> value > 0).count());
    assertEquals(1, results.stream().filter(value -> value == -409).count());
    String state = catalog.get(id).status();
    assertTrue(List.of("RESERVED", "WITHDRAWN").contains(state));
    assertEquals(
        "RESERVED".equals(state) ? 1 : 0,
        count("SELECT COUNT(*) FROM active_reservation WHERE listing_id=?", id));
  }

  @Test
  void simultaneousReviewersCommitExactlyOneDecision() throws Exception {
    long id = item(2);
    var results =
        race(
            List.of(
                () -> {
                  listings.review(5, id, 1, 1, "approve", "");
                  return id;
                },
                () -> {
                  listings.review(6, id, 1, 1, "reject", "补充照片。");
                  return id;
                }));
    assertEquals(1, results.stream().filter(value -> value > 0).count());
    assertEquals(1, results.stream().filter(value -> value == -409).count());
    assertEquals(2, members.history(id, 2).size());
    assertEquals(1, count("SELECT COUNT(*) FROM user_message WHERE listing_id=?", id));
  }

  @Test
  void sameRequestKeyAcrossDifferentListingsRollsBackTheLosingOrder() throws Exception {
    long first = available(), second = available();
    String key = UUID.randomUUID().toString();
    var results =
        race(
            List.of(
                () -> trading.create(1, first, 1, key), () -> trading.create(1, second, 1, key)));
    assertEquals(1, results.stream().filter(value -> value > 0).count());
    assertEquals(1, results.stream().filter(value -> value == -409).count());
    assertEquals(
        1, count("SELECT COUNT(*) FROM trade_order WHERE listing_id IN (?,?)", first, second));
    assertEquals(
        1,
        count("SELECT COUNT(*) FROM active_reservation WHERE listing_id IN (?,?)", first, second));
    assertEquals(
        1,
        count(
            "SELECT COUNT(*) FROM request_result WHERE actor_id=1 AND action='create' AND"
                + " request_key=?",
            key));
    assertEquals(
        1,
        List.of(catalog.get(first), catalog.get(second)).stream()
            .filter(item -> "AVAILABLE".equals(item.status()))
            .count());
  }

  @Test
  void feedbackRequiresCompletedOrderAndActualBuyer() {
    long id = trading.create(1, available(), 1, UUID.randomUUID().toString());
    fails(409, () -> feedback.submit(1, id, 5, ""));
    long done = completed();
    fails(403, () -> feedback.submit(2, done, 5, ""));
    fails(404, () -> feedback.submit(4, done, 5, ""));
    assertEquals(0, count("SELECT COUNT(*) FROM trade_feedback WHERE order_id IN (?,?)", id, done));
  }

  @Test
  void feedbackRetryIsIdempotentAndDifferentContentCannotOverwrite() {
    long order = completed();
    long id = feedback.submit(1, order, 4, "交接顺利。");
    assertEquals(id, feedback.submit(1, order, 4, "交接顺利。"));
    fails(409, () -> feedback.submit(1, order, 5, "改个评价"));
    assertEquals(1, count("SELECT COUNT(*) FROM trade_feedback WHERE order_id=?", order));
    assertEquals(
        1, count("SELECT COUNT(*) FROM order_event WHERE order_id=? AND action='feedback'", order));
    assertEquals(4, feedbackReads.forOrder(order, 2).get("rating"));
  }

  @ParameterizedTest
  @ValueSource(ints = {-1, 0, 6})
  void invalidRatingsLeaveCompletedOrderUnchanged(int rating) {
    long order = completed();
    fails(422, () -> feedback.submit(1, order, rating, ""));
    assertEquals(0, count("SELECT COUNT(*) FROM trade_feedback WHERE order_id=?", order));
    assertEquals("COMPLETED", orders.get(order, 1).status().name());
  }

  @Test
  void feedbackTextAndRatingBoundariesAndFrozenFulfillment() {
    long order = completed();
    fails(422, () -> feedback.submit(1, order, 1, "评".repeat(501)));
    db.governance(
        connection -> {
          Sql.update(connection, "UPDATE app_user SET frozen=TRUE WHERE id=1");
          return null;
        });
    try {
      feedback.submit(1, order, 1, "评".repeat(500));
    } finally {
      db.governance(
          connection -> {
            Sql.update(connection, "UPDATE app_user SET frozen=FALSE WHERE id=1");
            return null;
          });
    }
    assertEquals(500, ((String) feedbackReads.forOrder(order, 1).get("content")).length());
    feedback.submit(1, completed(), 5, null);
  }

  @Test
  void parallelIdenticalFeedbackProducesOneReviewAndOneEvent() throws Exception {
    long order = completed();
    var results =
        race(
            List.of(
                () -> feedback.submit(1, order, 5, "顺利"),
                () -> feedback.submit(1, order, 5, "顺利")));
    assertEquals(results.get(0), results.get(1));
    assertTrue(results.get(0) > 0);
    assertEquals(
        1, count("SELECT COUNT(*) FROM order_event WHERE order_id=? AND action='feedback'", order));
    assertEquals(
        1, count("SELECT COUNT(*) FROM user_message WHERE order_id=? AND title='收到一条成交评价'", order));
  }

  @Test
  void feedbackRemainsCommittedWhenNotificationProjectionRetries() {
    long order = completed();
    db.read(
        connection -> {
          Sql.update(
              connection,
              "ALTER TABLE user_message ADD CONSTRAINT test_feedback_notice_failure"
                  + " CHECK(title<>'收到一条成交评价') NOCHECK");
          return null;
        });
    try {
      feedback.submit(1, order, 5, "");
      assertEquals(1, count("SELECT COUNT(*) FROM trade_feedback WHERE order_id=?", order));
      assertEquals(
          1,
          count("SELECT COUNT(*) FROM order_event WHERE order_id=? AND action='feedback'", order));
      assertEquals(
          0,
          count("SELECT COUNT(*) FROM user_message WHERE order_id=? AND title='收到一条成交评价'", order));
    } finally {
      db.read(
          connection -> {
            Sql.update(
                connection,
                "ALTER TABLE user_message DROP CONSTRAINT test_feedback_notice_failure");
            return null;
          });
    }
    new campusloop.reliability.NotificationEvents(
            db, Clock.offset(CLOCK, java.time.Duration.ofSeconds(3)))
        .dispatchDue(16);
    assertEquals(
        1, count("SELECT COUNT(*) FROM user_message WHERE order_id=? AND title='收到一条成交评价'", order));
  }

  @Test
  void memberListingCountsAndPagesNeverIncludeAnotherSeller() {
    for (int index = 0; index < 12; index++) item(4);
    var page = members.mine(4, "PENDING_REVIEW", 1);
    assertEquals(10, ((List<?>) page.get("items")).size());
    assertEquals(13L, page.get("total"));
    assertEquals(2L, page.get("pages"));
    assertEquals(3, ((List<?>) members.mine(4, "PENDING_REVIEW", 2).get("items")).size());
    assertEquals(3, ((List<?>) members.mine(4, "PENDING_REVIEW", 3).get("items")).size());
    assertEquals(2, members.mine(4, "PENDING_REVIEW", 3).get("page"));
    fails(400, () -> members.mine(4, "INVALID", 1));
    fails(400, () -> members.mine(4, "all", 0));
    assertTrue((long) members.home(4).get("listings") >= 12);
  }

  @Test
  void inboxReadIsOwnerBoundAndRetrySafe() {
    long id =
        db.transaction(
            connection ->
                Sql.insert(
                    connection,
                    "INSERT INTO user_message(user_id,title,body,created_at)"
                        + " VALUES(1,'单条已读测试','正文',CURRENT_TIMESTAMP)"));
    fails(404, () -> members.readMessage(2, id));
    assertEquals(1, count("SELECT COUNT(*) FROM user_message WHERE id=? AND is_read=FALSE", id));
    members.readMessage(1, id);
    members.readMessage(1, id);
    assertEquals(1, count("SELECT COUNT(*) FROM user_message WHERE id=? AND is_read=TRUE", id));
    fails(400, () -> members.inbox(1, "INVALID", false, 1));
  }

  @Test
  void inboxFiltersAndOrderPagesUseSameTotalAsItems() {
    long order = completed();
    feedback.submit(1, order, 5, "");
    var inbox = members.inbox(2, "trade", true, 1);
    assertTrue((long) inbox.get("total") >= 1);
    assertTrue(((List<?>) inbox.get("messages")).size() <= 20);
    var filtered = orders.page(1, "buying", "COMPLETED", "测试闲置", 1);
    assertTrue((long) filtered.get("total") > 0);
    assertTrue(((List<?>) filtered.get("items")).size() <= 10);
    assertEquals(0L, orders.page(1, "buying", "all", "%_", 1).get("total"));
    fails(400, () -> orders.page(1, "INVALID", "all", "", 1));
    fails(400, () -> orders.page(1, "all", "INVALID", "", 1));
    fails(400, () -> orders.page(1, "all", "all", "", 100001));
  }

  @Test
  void profileUsesOptimisticVersionAndUnicodeInitial() {
    var service = new AccountService(db);
    int version = (int) members.profile(4).get("version");
    service.update(4, version, "🌿同学", "沙坪坝校区", "lavender", "简".repeat(200));
    assertEquals("🌿", catalog.user(4).getInitial());
    assertEquals("简".repeat(200), members.profile(4).get("bio"));
    fails(409, () -> service.update(4, version, "旧页面", "虎溪校区", "mint", ""));
    fails(422, () -> service.update(4, version + 1, " ", "虎溪校区", "mint", ""));
    fails(422, () -> service.update(4, version + 1, "昵称", "虎溪校区", "mint", "简".repeat(201)));
    assertEquals("🌿同学", catalog.user(4).name());
  }

  @Test
  void workspaceSeparatesMyNextActionFromWaitingForTheOtherParty() {
    db.transaction(
        connection -> {
          Sql.update(
              connection,
              "INSERT INTO app_user(id,username,display_name,password_hash,avatar_color,campus)"
                  + " SELECT 801,'task_buyer','待办买家',password_hash,'mint','虎溪校区' FROM app_user"
                  + " WHERE id=1");
          Sql.update(
              connection,
              "INSERT INTO app_user(id,username,display_name,password_hash,avatar_color,campus)"
                  + " SELECT 802,'task_seller','待办卖家',password_hash,'mint','虎溪校区' FROM app_user"
                  + " WHERE id=1");
          Sql.update(connection, "INSERT INTO auth_user_role VALUES(801,'MEMBER'),(802,'MEMBER')");
          return null;
        });
    long item = item(802);
    listings.review(5, item, 1, 1, "approve", "");
    long id = trading.create(801, item, 1, UUID.randomUUID().toString());
    assertTask(801, id, "等待卖家接单", true);
    assertTask(802, id, "确认是否接单", false);
    trading.act(802, id, "accept", 1, UUID.randomUUID().toString());
    assertTask(801, id, "等待卖家交付", true);
    assertTask(802, id, "安排线下交付", false);
    trading.act(802, id, "handover", 2, UUID.randomUUID().toString());
    assertTask(801, id, "检查商品并确认", false);
    assertTask(802, id, "等待买家确认", true);
  }

  private static void assertTask(long actor, long order, String label, boolean waiting) {
    Object tasks = members.home(actor).get("tasks");
    assertTrue(
        ((List<?>) tasks)
            .stream()
                .anyMatch(
                    task ->
                        task instanceof Map<?, ?> item
                            && ("/orders?id=" + order).equals(item.get("path"))
                            && label.equals(item.get("label"))
                            && Boolean.valueOf(waiting).equals(item.get("waiting"))));
  }

  @Test
  void persistedReviewAndFeedbackRemainAfterDatabaseReopens() throws Exception {
    var file = Files.createTempDirectory("campusloop-reopen-").resolve("test");
    long id;
    try (var first = new Database(file)) {
      SeedData.initialize(first, CLOCK, true);
      var listingService = new ListingService(first, CLOCK);
      id = listingService.publish(2, draft(), "assets/images/keyboard.jpg");
      listingService.review(5, id, 1, 1, "reject", "补充实拍信息。");
      new FeedbackService(first, CLOCK).submit(1, 2, 5, "描述一致。");
    }
    try (var reopened = new Database(file)) {
      SeedData.initialize(reopened, CLOCK, true);
      assertEquals("WITHDRAWN", new CatalogRepository(reopened).get(id).status());
      assertEquals(2, new MemberRepository(reopened).history(id, 2).size());
      assertEquals(5, new FeedbackRepository(reopened).forOrder(2, 1).get("rating"));
    }
  }

  private static List<Long> race(List<Callable<Long>> commands) throws Exception {
    var executor = Executors.newFixedThreadPool(commands.size());
    var ready = new CountDownLatch(commands.size());
    var start = new CountDownLatch(1);
    List<java.util.concurrent.Future<Long>> futures = new ArrayList<>();
    try {
      for (var command : commands)
        futures.add(
            executor.submit(
                () -> {
                  ready.countDown();
                  assertTrue(start.await(10, TimeUnit.SECONDS));
                  try {
                    return command.call();
                  } catch (BusinessException error) {
                    return -(long) error.getStatus();
                  }
                }));
      assertTrue(ready.await(10, TimeUnit.SECONDS));
      start.countDown();
      List<Long> result = new ArrayList<>();
      for (var future : futures) result.add(future.get(15, TimeUnit.SECONDS));
      return List.copyOf(result);
    } finally {
      start.countDown();
      executor.shutdownNow();
      assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
    }
  }
}

package campusloop;

import static org.junit.jupiter.api.Assertions.*;

import campusloop.application.*;
import campusloop.authorization.*;
import campusloop.domain.OrderStatus;
import campusloop.persistence.*;
import campusloop.reliability.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// 使用独立真实数据库验证发件箱、截止边界、恢复及检查器对损坏数据的定位。
final class ReliabilityIntegrationTest {
  @TempDir static Path directory;
  private static Path baseline;
  private Path file;
  private Database db;
  private MutableClock clock;
  private NotificationEvents events;
  private OrderService trading;
  private OrderRepository orders;
  private OrderExpiry expiry;
  private final AccessSubject admin = subject(6, "ADMIN");
  private final AccessSubject auditor = subject(8, "AUDITOR");

  @BeforeAll
  static void baseline() throws Exception {
    baseline = directory.resolve("baseline");
    try (var database = new Database(baseline)) {
      SeedData.initialize(database, new MutableClock(), true);
      ScopedPolicyFixture.install(database);
    }
  }

  @BeforeEach
  void setup() throws Exception {
    file = directory.resolve(UUID.randomUUID().toString());
    Files.copy(Path.of(baseline + ".mv.db"), Path.of(file + ".mv.db"));
    db = new Database(file);
    clock = new MutableClock();
    events = new NotificationEvents(db, clock);
    trading = new OrderService(db, clock, events);
    orders = new OrderRepository(db);
    expiry = new OrderExpiry(db, clock, events);
  }

  @AfterEach
  void close() {
    if (db != null) db.close();
  }

  private static AccessSubject subject(long user, String role) {
    return AccessSubject.session(user, Set.of(role), UUID.randomUUID().toString());
  }

  private static String key() {
    return UUID.randomUUID().toString();
  }

  private long order() {
    return trading.create(1, 1, 1, key());
  }

  private long scalar(String sql, Object... values) {
    return db.read(
        c -> {
          try (var statement = Sql.prepare(c, sql, values);
              var rows = statement.executeQuery()) {
            rows.next();
            return rows.getLong(1);
          }
        });
  }

  private void update(String sql, Object... values) {
    db.transaction(
        c -> {
          Sql.update(c, sql, values);
          return null;
        });
  }

  private void fails(int status, org.junit.jupiter.api.function.Executable action) {
    assertEquals(status, assertThrows(BusinessException.class, action).getStatus());
  }

  private long event(long order) {
    return scalar(
        "SELECT id FROM notification_event WHERE source_kind='ORDER' AND source_id=? ORDER BY id"
            + " LIMIT 1",
        order);
  }

  private List<ConsistencyChecks.Finding> findings() {
    return db.snapshot(c -> new ConsistencyChecks().inspect(c, LocalDateTime.now(clock)));
  }

  private ConsistencyChecks.Finding finding(String code) {
    return findings().stream().filter(row -> code.equals(row.code())).findFirst().orElseThrow();
  }

  private void change(PolicyChange change) {
    var service = new GovernanceService(db, clock);
    long revision = db.read(c -> PolicyState.load(c).revision());
    service.submit(
        admin, "test-session", service.preview(admin, "test-session", change, revision).getToken());
  }

  private NotificationEvents failingEvents() {
    return new NotificationEvents(
        db,
        clock,
        List.of(
            new EventObserver() {
              public String code() {
                return "inbox-v1";
              }

              public void project(Connection c, NotificationEvent event) throws SQLException {
                throw new SQLException("测试投影故障", "23513");
              }
            }));
  }

  private long pendingEvent(long... recipients) {
    return db.transaction(
        c ->
            events.append(
                c,
                "TEST_NOTICE",
                "ORDER",
                1,
                1000,
                "可靠通知测试",
                "固定的通知正文",
                LocalDateTime.now(clock),
                recipients));
  }

  @Test
  void successfulBusinessStoresIntentAndProjectsMessage() {
    long id = order(), event = event(id);
    assertEquals("REQUESTED", orders.get(id, 1).status().name());
    assertEquals(
        1,
        scalar(
            "SELECT COUNT(*) FROM notification_delivery WHERE event_id=? AND delivered_at IS NOT"
                + " NULL AND attempts=1",
            event));
    assertEquals(
        1, scalar("SELECT COUNT(*) FROM user_message WHERE event_id=? AND user_id=2", event));
    assertEquals(orders.get(id, 1).createdAt().plusMinutes(30), orders.get(id, 1).deadline());
  }

  @Test
  void projectionFailureKeepsCommittedOrderAndAuthorityAudit() {
    long id = new OrderService(db, clock, failingEvents()).create(1, 1, 1, key());
    assertEquals(OrderStatus.REQUESTED, orders.get(id, 1).status());
    assertEquals(1, scalar("SELECT COUNT(*) FROM active_reservation WHERE order_id=?", id));
    assertEquals(
        1,
        scalar(
            "SELECT COUNT(*) FROM auth_audit WHERE action='order:create' AND target_id=? AND"
                + " result='SUCCESS'",
            id));
    assertEquals(0, scalar("SELECT COUNT(*) FROM user_message WHERE event_id=?", event(id)));
    assertEquals(
        1,
        scalar(
            "SELECT COUNT(*) FROM notification_delivery WHERE event_id=? AND delivered_at IS NULL"
                + " AND attempts=1",
            event(id)));
  }

  @Test
  void retryUsesExactDeadlineAndBackoffWithoutDuplicatingIntent() {
    long id = new OrderService(db, clock, failingEvents()).create(1, 1, 1, key());
    assertEquals(
        1,
        scalar(
            "SELECT COUNT(*) FROM notification_delivery WHERE event_id=? AND last_error LIKE"
                + " '%23513%'",
            event(id)));
    clock.advance(Duration.ofMillis(1999));
    assertEquals(0, events.dispatchDue(16).attempted());
    clock.advance(Duration.ofMillis(1));
    assertEquals(1, failingEvents().dispatchDue(16).failed());
    clock.advance(Duration.ofMillis(3999));
    assertEquals(0, events.dispatchDue(16).attempted());
    clock.advance(Duration.ofMillis(1));
    assertEquals(1, events.dispatchDue(16).delivered());
    assertEquals(1, scalar("SELECT COUNT(*) FROM notification_event WHERE source_id=?", id));
    assertEquals(1, scalar("SELECT COUNT(*) FROM user_message WHERE event_id=?", event(id)));
    assertEquals(
        3, scalar("SELECT attempts FROM notification_delivery WHERE event_id=?", event(id)));
  }

  @Test
  void partialObserverWorkRollsBackAllRecipientsThenRecovers() {
    long event = pendingEvent(1, 2);
    var partial =
        new NotificationEvents(
            db,
            clock,
            List.of(
                new EventObserver() {
                  public String code() {
                    return "inbox-v1";
                  }

                  public void project(Connection c, NotificationEvent notice) throws SQLException {
                    new InboxProjection()
                        .project(
                            c,
                            new NotificationEvent(
                                notice.id(),
                                notice.kind(),
                                notice.sourceKind(),
                                notice.sourceId(),
                                notice.sourceEventId(),
                                notice.title(),
                                notice.body(),
                                notice.createdAt(),
                                List.of(1L)));
                    throw new SQLException("第二位收件人故障", "23513");
                  }
                }));
    assertEquals(1, partial.dispatchDue(16).failed());
    assertEquals(0, scalar("SELECT COUNT(*) FROM user_message WHERE event_id=?", event));
    clock.advance(Duration.ofSeconds(2));
    assertEquals(1, events.dispatchDue(16).delivered());
    assertEquals(2, scalar("SELECT COUNT(*) FROM user_message WHERE event_id=?", event));
  }

  @Test
  void replayRetainsReadStateAndOriginalMessageIdentity() {
    long id = order(), event = event(id);
    long message = scalar("SELECT id FROM user_message WHERE event_id=?", event);
    new MemberRepository(db).readMessage(2, message);
    events.replay(admin, event);
    events.replay(admin, event);
    assertEquals(message, scalar("SELECT id FROM user_message WHERE event_id=?", event));
    assertEquals(
        1, scalar("SELECT COUNT(*) FROM user_message WHERE event_id=? AND is_read=TRUE", event));
    assertEquals(
        1, scalar("SELECT COUNT(*) FROM order_event WHERE order_id=? AND action='create'", id));
    assertEquals(3, scalar("SELECT attempts FROM notification_delivery WHERE event_id=?", event));
  }

  @Test
  void businessKeyReplayCreatesOneEventAndOneRecipientMessage() {
    String key = key();
    long id = trading.create(1, 1, 1, key);
    assertEquals(id, trading.create(1, 1, 1, key));
    assertEquals(1, scalar("SELECT COUNT(*) FROM notification_event WHERE source_id=?", id));
    assertEquals(1, scalar("SELECT COUNT(*) FROM user_message WHERE event_id=?", event(id)));
  }

  @Test
  void concurrentDispatchersProjectOnce() throws Exception {
    long event = pendingEvent(2);
    var pool = Executors.newFixedThreadPool(8);
    var start = new CountDownLatch(1);
    try {
      List<Future<Integer>> futures = new ArrayList<>();
      for (int i = 0; i < 8; i++)
        futures.add(
            pool.submit(
                () -> {
                  start.await();
                  return new NotificationEvents(db, clock).dispatchDue(16).delivered();
                }));
      start.countDown();
      int delivered = 0;
      for (var future : futures) delivered += future.get(10, TimeUnit.SECONDS);
      assertEquals(1, delivered);
      assertEquals(1, scalar("SELECT COUNT(*) FROM user_message WHERE event_id=?", event));
      assertEquals(1, scalar("SELECT attempts FROM notification_delivery WHERE event_id=?", event));
    } finally {
      pool.shutdownNow();
      assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
    }
  }

  @Test
  void reopeningDatabaseRecoversPendingDelivery() {
    long id = new OrderService(db, clock, failingEvents()).create(1, 1, 1, key());
    db.close();
    db = new Database(file);
    clock.advance(Duration.ofSeconds(2));
    assertEquals(1, new NotificationEvents(db, clock).dispatchDue(16).delivered());
    assertEquals(1, scalar("SELECT COUNT(*) FROM user_message WHERE event_id=?", event(id)));
  }

  @Test
  void authorityAuditFailureRollsBackIntentAndNeverCallsObserver() {
    AtomicInteger calls = new AtomicInteger();
    var observer =
        new NotificationEvents(
            db,
            clock,
            List.of(
                new EventObserver() {
                  public String code() {
                    return "inbox-v1";
                  }

                  public void project(Connection c, NotificationEvent event) {
                    calls.incrementAndGet();
                  }
                }));
    update(
        "ALTER TABLE auth_audit ADD CONSTRAINT reject_create CHECK(action<>'order:create')"
            + " NOCHECK");
    assertThrows(
        IllegalStateException.class,
        () -> new OrderService(db, clock, observer).create(1, 1, 1, key()));
    assertEquals(0, calls.get());
    assertEquals(0, scalar("SELECT COUNT(*) FROM notification_event"));
    assertEquals("AVAILABLE", new CatalogRepository(db).get(1).status());
    assertEquals(0, scalar("SELECT COUNT(*) FROM active_reservation WHERE listing_id=1"));
  }

  @Test
  void failedIntentInsertRollsBackOrderAndDomainEvent() {
    long before = scalar("SELECT COUNT(*) FROM order_event");
    update(
        "ALTER TABLE notification_event ADD CONSTRAINT reject_intent"
            + " CHECK(event_kind<>'ORDER_CREATED')");
    assertThrows(IllegalStateException.class, this::order);
    assertEquals(before, scalar("SELECT COUNT(*) FROM order_event"));
    assertEquals(2, scalar("SELECT COUNT(*) FROM trade_order"));
    assertEquals(0, scalar("SELECT COUNT(*) FROM notification_event"));
  }

  @Test
  void duplicateAndEmptyObserverRegistrationsAreRejected() {
    assertThrows(
        IllegalArgumentException.class, () -> new NotificationEvents(db, clock, List.of()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new NotificationEvents(
                db, clock, List.of(new InboxProjection(), new InboxProjection())));
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 101})
  void maintenanceBatchBoundsAreExplicit(int limit) {
    assertThrows(IllegalArgumentException.class, () -> events.dispatchDue(limit));
    assertThrows(IllegalArgumentException.class, () -> expiry.expireDue(limit));
  }

  @Test
  void oneMillisecondBeforeDeadlineDoesNotClose() {
    long id = order();
    clock.advance(Duration.ofMinutes(30).minusMillis(1));
    assertFalse(expiry.expireOne(id));
    assertEquals(OrderStatus.REQUESTED, orders.get(id, 1).status());
    assertEquals(1, scalar("SELECT COUNT(*) FROM active_reservation WHERE order_id=?", id));
  }

  @Test
  void exactDeadlineClosesOnceAndNotifiesBothPartiesWithSystemIdentity() {
    long id = order();
    clock.advance(Duration.ofMinutes(30));
    assertTrue(expiry.expireOne(id));
    assertFalse(expiry.expireOne(id));
    assertEquals(OrderStatus.EXPIRED, orders.get(id, 1).status());
    assertEquals("AVAILABLE", new CatalogRepository(db).get(1).status());
    assertEquals(0, scalar("SELECT COUNT(*) FROM active_reservation WHERE order_id=?", id));
    assertEquals(
        1,
        scalar(
            "SELECT COUNT(*) FROM order_event WHERE order_id=? AND action='expire' AND actor_id IS"
                + " NULL",
            id));
    assertEquals(
        1,
        scalar(
            "SELECT COUNT(*) FROM auth_audit WHERE action='order:expire' AND target_id=? AND"
                + " actor_id IS NULL",
            id));
    assertEquals(
        2,
        scalar(
            "SELECT COUNT(*) FROM user_message m JOIN notification_event e ON e.id=m.event_id WHERE"
                + " e.source_id=? AND e.event_kind='ORDER_EXPIRED'",
            id));
    assertTrue(orders.events(id, 1).stream().anyMatch(row -> "系统维护".equals(row.get("actor"))));
  }

  @Test
  void acceptedOrdersContinueAfterOriginalDeadline() {
    long id = order();
    clock.advance(Duration.ofMinutes(30).minusMillis(1));
    trading.act(2, id, "accept", 1, key());
    clock.advance(Duration.ofHours(1));
    assertFalse(expiry.expireOne(id));
    assertEquals(OrderStatus.WAITING_HANDOVER, orders.get(id, 1).status());
    trading.act(2, id, "handover", 2, key());
    trading.act(1, id, "confirm", 3, key());
    assertEquals(OrderStatus.COMPLETED, orders.get(id, 1).status());
  }

  @Test
  void deadlineAcceptanceIsRejectedEvenBeforeMaintenanceRuns() {
    long id = order();
    clock.advance(Duration.ofMinutes(30));
    fails(409, () -> trading.act(2, id, "accept", 1, key()));
    assertEquals(
        0, scalar("SELECT COUNT(*) FROM order_event WHERE order_id=? AND action='accept'", id));
    assertTrue(expiry.expireOne(id));
  }

  @Test
  void frozenSellerDoesNotRegainPublicListingOnExpiry() {
    long id = order();
    change(new PolicyChange.AccountState(2, "freeze", "验证到期释放与冻结的衔接"));
    clock.advance(Duration.ofMinutes(30));
    assertTrue(expiry.expireOne(id));
    assertEquals("WITHDRAWN", new CatalogRepository(db).get(1).status());
    assertEquals(OrderStatus.EXPIRED, orders.get(id, 1).status());
  }

  @Test
  void concurrentExpiryAndAcceptanceAtDeadlineCannotProduceAcceptedOrder() throws Exception {
    long id = order();
    clock.advance(Duration.ofMinutes(30));
    var pool = Executors.newFixedThreadPool(2);
    var start = new CountDownLatch(1);
    try {
      var close =
          pool.submit(
              () -> {
                start.await();
                return expiry.expireOne(id);
              });
      var accept =
          pool.submit(
              () -> {
                start.await();
                try {
                  trading.act(2, id, "accept", 1, key());
                  return 200;
                } catch (BusinessException rejected) {
                  return rejected.getStatus();
                }
              });
      start.countDown();
      assertTrue(close.get(10, TimeUnit.SECONDS));
      assertEquals(409, accept.get(10, TimeUnit.SECONDS));
      assertEquals(OrderStatus.EXPIRED, orders.get(id, 1).status());
      assertEquals(
          0, scalar("SELECT COUNT(*) FROM order_event WHERE order_id=? AND action='accept'", id));
    } finally {
      pool.shutdownNow();
      assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
    }
  }

  @Test
  void concurrentExpiryWorkersCloseOnlyOnce() throws Exception {
    long id = order();
    clock.advance(Duration.ofMinutes(30));
    var pool = Executors.newFixedThreadPool(4);
    var start = new CountDownLatch(1);
    try {
      List<Future<Boolean>> futures = new ArrayList<>();
      for (int i = 0; i < 4; i++)
        futures.add(
            pool.submit(
                () -> {
                  start.await();
                  return expiry.expireOne(id);
                }));
      start.countDown();
      int closed = 0;
      for (var future : futures) if (future.get(10, TimeUnit.SECONDS)) closed++;
      assertEquals(1, closed);
      assertEquals(
          1, scalar("SELECT COUNT(*) FROM order_event WHERE order_id=? AND action='expire'", id));
    } finally {
      pool.shutdownNow();
      assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
    }
  }

  @Test
  void inconsistentReservationIsPreservedForInvestigation() {
    long id = order();
    update("DELETE FROM active_reservation WHERE order_id=?", id);
    clock.advance(Duration.ofMinutes(30));
    assertThrows(IllegalStateException.class, () -> expiry.expireOne(id));
    assertEquals(OrderStatus.REQUESTED, orders.get(id, 1).status());
    assertEquals("ERROR", finding("open-reservation").severity());
    assertEquals("ERROR", finding("listing-reserved").severity());
    assertEquals(
        0, scalar("SELECT COUNT(*) FROM order_event WHERE order_id=? AND action='expire'", id));
  }

  @Test
  void batchLimitMakesProgressWithoutSkippingDueOrders() {
    trading.create(1, 1, 1, key());
    trading.create(1, 2, 1, key());
    trading.create(1, 3, 1, key());
    clock.advance(Duration.ofMinutes(30));
    for (int i = 0; i < 3; i++) assertEquals(1, expiry.expireDue(1).closed());
    assertEquals(0, expiry.expireDue(1).closed());
    assertEquals(3, scalar("SELECT COUNT(*) FROM trade_order WHERE status='EXPIRED'"));
  }

  @Test
  void terminalExpiryLeavesOngoingCountsAndAccountDisableRulesConsistent() {
    long id = trading.create(4, 1, 1, key());
    clock.advance(Duration.ofMinutes(30));
    assertTrue(expiry.expireOne(id));
    assertEquals(
        0L, orders.page(AccessSubject.assigned(4), "all", "ongoing", "", 1, false).get("total"));
    assertEquals(
        1L, orders.page(AccessSubject.assigned(4), "all", "EXPIRED", "", 1, false).get("total"));
    change(new PolicyChange.AccountState(4, "disable", "所有参与交易均已结束"));
    assertFalse(new CatalogRepository(db).user(4).enabled());
  }

  @Test
  void nullLegacyDeadlineFallsBackAndMigrationPreservesStoredDeadline() throws Exception {
    long id = order();
    update("UPDATE trade_order SET accept_deadline=NULL WHERE id=?", id);
    assertEquals(orders.get(id, 1).createdAt().plusMinutes(30), orders.get(id, 1).deadline());
    InfrastructureBootstrap.initialize(db, clock);
    assertEquals(
        1,
        scalar("SELECT COUNT(*) FROM trade_order WHERE id=? AND accept_deadline IS NOT NULL", id));
    LocalDateTime earlier = LocalDateTime.now(clock).plusMinutes(12);
    update("UPDATE trade_order SET accept_deadline=? WHERE id=?", earlier, id);
    InfrastructureBootstrap.initialize(db, clock);
    assertEquals(earlier, orders.get(id, 1).deadline());
  }

  @Test
  void runtimePermissionMigrationDoesNotRestoreRevokedGrant() {
    update("DELETE FROM auth_grant WHERE role_code='AUDITOR' AND permission_code='system:read'");
    InfrastructureBootstrap.initialize(db, clock);
    assertEquals(
        0,
        scalar(
            "SELECT COUNT(*) FROM auth_grant WHERE role_code='AUDITOR' AND"
                + " permission_code='system:read'"));
  }

  @Test
  void healthySeedPassesTwentyThreeLeafChecksAndPersistsSixGroups() {
    var findings = findings();
    assertEquals(23, findings.size());
    assertTrue(findings.stream().allMatch(row -> "OK".equals(row.severity())));
    long run = new ConsistencyService(db, clock).run(auditor);
    assertEquals(23, scalar("SELECT COUNT(*) FROM consistency_result WHERE run_id=?", run));
    assertEquals(
        6,
        scalar("SELECT COUNT(DISTINCT group_label) FROM consistency_result WHERE run_id=?", run));
    assertEquals(
        0, scalar("SELECT error_checks+warning_checks FROM consistency_run WHERE id=?", run));
  }

  @Test
  void corruptSnapshotAndFeedbackAreReportedWithoutRepairingData() {
    update("UPDATE trade_order SET content_version=99 WHERE id=2");
    new FeedbackService(db, clock).submit(1, 2, 5, "");
    update("UPDATE trade_order SET status='CANCELLED' WHERE id=2");
    assertEquals("ERROR", finding("snapshot-relation").severity());
    assertEquals("ERROR", finding("feedback-eligibility").severity());
    assertEquals(99, scalar("SELECT content_version FROM trade_order WHERE id=2"));
  }

  @Test
  void roleCycleIsReportedInPolicyCheck() {
    update("INSERT INTO auth_role_edge VALUES('REVIEWER','ADMIN')");
    var result = finding("policy-constraints");
    assertEquals("ERROR", result.severity());
    assertTrue(result.samples().contains("循环"));
  }

  @Test
  void deliveredMarkerWithoutRecipientMessageIsReported() {
    long event = pendingEvent(2);
    update(
        "UPDATE notification_delivery SET delivered_at=? WHERE event_id=?",
        LocalDateTime.now(clock),
        event);
    var result = finding("inbox-projection");
    assertEquals("ERROR", result.severity());
    assertTrue(result.samples().contains("#" + event));
    events.replay(admin, event);
    assertEquals("OK", finding("inbox-projection").severity());
  }

  @Test
  void eventSourceAndRecipientCorruptionAreReported() {
    long event = pendingEvent(2);
    update("UPDATE notification_event SET source_event_id=999999 WHERE id=?", event);
    assertEquals("ERROR", finding("event-registration").severity());
    update("UPDATE notification_event SET source_event_id=1000 WHERE id=?", event);
    assertEquals("OK", finding("event-registration").severity());
    update("DELETE FROM notification_recipient WHERE event_id=?", event);
    assertEquals("ERROR", finding("event-registration").severity());
  }

  @Test
  void overdueQueueIsWarningAndTurnsHealthyAfterMaintenance() {
    order();
    clock.advance(Duration.ofMinutes(30));
    assertEquals("WARNING", finding("overdue-queue").severity());
    assertFalse(findings().stream().anyMatch(row -> "ERROR".equals(row.severity())));
    assertEquals(1, expiry.expireDue(32).closed());
    events.dispatchDue(32);
    assertTrue(findings().stream().allMatch(row -> "OK".equals(row.severity())));
  }

  @Test
  void runtimeReadAndOperateRemainSeparateAndRevocationIsImmediate() {
    try (var runtime = new RuntimeMaintenance(db, clock, events)) {
      var views = new OperationsRepository(db, clock, runtime);
      assertNotNull(views.overview(auditor, "all", 1, null));
      fails(403, () -> runtime.runNow(auditor));
      fails(403, () -> events.replay(auditor, pendingEvent(2)));
      update("DELETE FROM auth_grant WHERE role_code='AUDITOR' AND permission_code='system:read'");
      fails(403, () -> views.overview(auditor, "all", 1, null));
      fails(403, () -> new ConsistencyService(db, clock).run(auditor));
    }
  }

  @Test
  void runtimeLifecycleStartsOnceAndStopsBeforeDatabaseCloses() throws Exception {
    var runtime = new RuntimeMaintenance(db, clock, events);
    runtime.start();
    runtime.start();
    assertTrue(runtime.isRunning());
    runtime.close();
    assertFalse(runtime.isRunning());
    assertNotNull(new CatalogRepository(db).user(1));
  }

  private static final class MutableClock extends Clock {
    private Instant now = Instant.parse("2026-11-01T10:00:00Z");

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return Clock.fixed(now, zone);
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
